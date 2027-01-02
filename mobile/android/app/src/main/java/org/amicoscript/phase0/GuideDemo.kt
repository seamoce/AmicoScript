package org.amicoscript.phase0

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/** An isolated copy of the controls. Restarting creates fresh screen state, not just a new finger mark. */
@Composable
internal fun GuideDemo(app: PhaseApp, palette: ReadingPalette, tip: Tip, initialLineTap: LineTap, active: Boolean, leave: () -> Unit) {
    val wide = phoneLandscape()
    val sentence = tip.done ?: return
    LaunchedEffect(wide) { if (!tip.playable(wide)) leave() }
    if (!tip.playable(wide)) return
    var turn by remember(tip) { mutableIntStateOf(0) }
    // The Guide has its own choice. Trying an option never writes a preference.
    var lineTap by rememberSaveable(tip, initialLineTap) { mutableStateOf(initialLineTap) }
    val title = stringResource(tip.guideTitle)
    val result = stringResource(if (tip == Tip.Listen) when (lineTap) {
        LineTap.Continue -> R.string.guide_line_continue
        LineTap.OnlyLine -> R.string.guide_line_only
        LineTap.MoveOnly -> R.string.guide_line_move
    } else sentence)
    key(tip, turn, lineTap) {
        val run = remember { GuideRun() }
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        DisposableEffect(run, lifecycle) {
            val watcher = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) run.interrupt() }
            lifecycle.addObserver(watcher)
            onDispose { lifecycle.removeObserver(watcher) }
        }
        LaunchedEffect(active) { if (!active) run.interrupt() }
        val clips = exampleClips()
        val colors = MaterialTheme.colorScheme
        Column(Modifier.fillMaxSize().background(colors.surface).onFirstTouch(run::interrupt)
            .safeDrawingPadding().semantics { paneTitle = title; isTraversalGroup = true }) {
            Text(title, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                .semantics { heading(); traversalIndex = -2f }, style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                val small = (wide && maxHeight < 320.dp) || LocalDensity.current.fontScale > 1.4f
                var origin by remember { mutableStateOf(Offset.Zero) }
                Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }
                    .then(if (run.playing) Modifier.clearAndSetSemantics { } else Modifier)) {
                    CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
                        if (tip == Tip.Select) ExampleLibrary(clips, run)
                        else ExampleReader(app, clips[1], palette, tip, lineTap, run, wide, small, leave)
                    }
                }
                val edge = colors.scrim
                Spacer(Modifier.matchParentSize().drawBehind {
                    val mark = run.mark ?: return@drawBehind
                    val shift = if (tip == Tip.Swipe) run.swipeShift else 0f
                    val radius = if (tip == Tip.Full) 10.dp else 16.dp
                    drawFingerMark(mark.first + Offset(shift, 0f) - origin, radius.toPx() * if (mark.down) .86f else 1f,
                        mark.alpha, edge, mark.hold)
                    mark.second?.let { drawFingerMark(it - origin, radius.toPx() * .86f, mark.alpha, edge) }
                })
                if (!run.playing) {
                    val spot = remember(run, origin) { run.targets[tip]?.control?.translate(-origin) }
                    DemoResult(spot, result.takeIf { run.succeeded }, if (run.replay) ({ turn++ }) else null, leave,
                        beside = wide && tip != Tip.Select, lineTap.takeIf { tip == Tip.Listen }) { choice -> if (lineTap == choice) turn++ else lineTap = choice }
                }
                // The real rows and library also handle Back. This handler goes last, in the same box, so Back closes the example.
                BackHandler(active, leave)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DemoResult(spot: Rect?, sentence: String?, again: (() -> Unit)?, leave: () -> Unit,
                       /** In landscape the card stays over the transcript and leaves the player free. */ beside: Boolean,
                       /** The ways to play this example, when it has more than one. */ lineTap: LineTap?, choose: (LineTap) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Layout({
        Surface(modifier = if (sentence == null) Modifier else Modifier.semantics { paneTitle = sentence },
            shape = cardShape, color = colors.inverseSurface, contentColor = colors.inverseOnSurface, shadowElevation = 6.dp) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                // Not PillTabs: the layout below asks for the height of the card before it measures it, and PillTabs cannot answer.
                if (lineTap != null) FlowRow(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 6.dp).selectableGroup(),
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    // Narrower than the tabs, so the three stay on one line on a 360 dp phone.
                    val pill = PillColors(colors.inverseOnSurface.copy(alpha = .16f), colors.inverseOnSurface, colors.inverseOnSurface.copy(alpha = .75f))
                    LineTap.entries.forEach { PillTab(stringResource(it.title), it == lineTap, Modifier, Role.RadioButton, pill, padding = 8.dp) { choose(it) } }
                }
                Column(Modifier.padding(start = 12.dp, end = 12.dp, top = if (lineTap == null) 12.dp else 4.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (sentence != null) Text(sentence, style = MaterialTheme.typography.titleMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), modifier = Modifier.fillMaxWidth()) {
                        if (again != null) TextButton(again, Modifier.heightIn(min = 48.dp), colors = ButtonDefaults.textButtonColors(contentColor = colors.inverseOnSurface)) {
                            Text(stringResource(R.string.guide_replay))
                        }
                        Button(leave, Modifier.heightIn(min = 48.dp), colors = cobaltButton()) { Text(stringResource(R.string.guide_close_example)) }
                    }
                }
            }
        }
    }, Modifier.fillMaxSize().semantics { isTraversalGroup = true; traversalIndex = -1f }) { items, size ->
        val item = items.single()
        val side = minOf(12.dp.toPx(), size.maxWidth / 4f, size.maxHeight / 4f)
        val player = if (beside) size.maxWidth * playerShare else 0f
        val rtl = layoutDirection == LayoutDirection.Rtl
        val safe = Rect(side + if (rtl) 0f else player, side, size.maxWidth - side - if (rtl) player else 0f, size.maxHeight - side)
        val width = 400.dp.toPx()
        val room = if (spot == null) safe else roomForWords(roomsBeside(safe, spot, 8.dp.toPx(), 176.dp.toPx())) {
            item.maxIntrinsicHeight(minOf(it, width).toInt()).toFloat()
        } ?: safe
        val result = item.measure(size.copy(minWidth = 0, minHeight = 0, maxWidth = minOf(room.width, width).toInt(), maxHeight = room.height.toInt()))
        layout(size.maxWidth, size.maxHeight) {
            result.place((room.center.x - result.width / 2f).roundToInt(), (room.bottom - result.height).roundToInt())
        }
    }
}

private data class Fingers(val first: Offset, val alpha: Float, val down: Boolean, val second: Offset? = null, val hold: Float = 0f)

@Stable
private class GuideRun {
    val targets = TipTargets(allowClipped = true)
    var playing by mutableStateOf(true)
        private set
    var succeeded by mutableStateOf(false)
        private set
    var replay by mutableStateOf(false)
        private set
    var mark by mutableStateOf<Fingers?>(null)
    var swipe by mutableStateOf<Float?>(null)
    var swipeShift by mutableFloatStateOf(0f)
    /** Release a held control before the user's down event reaches it. */
    var lift: (() -> Unit)? = null

    fun interrupt() {
        if (!playing) return
        playing = false
        swipe = null
        mark = null
        release()
    }

    fun release() { val up = lift; lift = null; up?.invoke() }
    fun tried() { if (!playing) succeeded = true }

    suspend fun play(tip: Tip, timing: GuideTiming, prepare: suspend () -> Unit = {}, drive: suspend (GuideStep, Rect?) -> Unit) {
        replay = !motionOff()
        if (!playing) return
        val start = withTimeoutOrNull(260) { snapshotFlow { targets[tip]?.control }.first { it != null } }
        if (start == null && playing) prepare()
        val spot = start ?: withTimeoutOrNull(400) { snapshotFlow { targets[tip]?.control }.first { it != null } }
        if (!replay) {
            delay(650)
            if (playing) {
                drive(timing.at(timing.end), spot)
                // Let the real row read the final offset before returning control to the user.
                if (swipe != null) withFrameNanos { }
            }
        } else {
            val zero = withFrameNanos { it }
            while (playing) {
                val step = timing.at(withFrameNanos { (it - zero) / 1_000_000 })
                if (!playing) break
                drive(step, spot)
                if (step.finished) break
            }
        }
        if (playing) {
            playing = false
            succeeded = true
            mark = null
            swipe = null
            release()
        }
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

@Composable
private fun ExampleLibrary(clips: List<Clip>, run: GuideRun) {
    val texts = stringArrayResource(R.array.example_texts)
    val entries = remember(clips, texts.toList()) { clips.mapIndexed { i, clip ->
        LibraryEntry(clip, Run(clip.id, clip.id, "", "", CHECKPOINT_VERSION, clip.duration, Int.MAX_VALUE, 1, 0.0), Line(0.0, 5.0, texts[i]))
    } }
    var picked by remember { mutableStateOf<List<String>?>(null) }
    val list = rememberLazyListState()
    LaunchedEffect(run) {
        run.play(Tip.Select, GuideTiming.Select, prepare = { list.requestScrollToItem(1) }) { step, spot ->
            run.mark = spot?.center?.let { Fingers(it, step.alpha, step.down, hold = step.travel) }
            if (step.released && picked == null) picked = listOf(clips[0].id)
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 680.dp).fillMaxSize()) {
            NotebookLibrary(null, clips, clips, entries, list, rememberLazyListState(), emptyList(), null, { }, busy = false, notificationControls = true,
                search = false, query = remember { TextFieldState() }, onSearch = { }, onOpen = { }, onImport = { }, onModels = { }, onSettings = { }, onNotifications = { },
                resumeDraft = { }, saveDraft = { }, discardDraft = { }, organization = LibraryOrganization(), filter = LibraryFilter(), onFilter = { }, onTag = { },
                folders = false, onFolders = { }, onPlace = { }, onOrganize = { }, picked = picked, onPick = { picked = it; if (!it.isNullOrEmpty()) run.tried() }, onRename = { }, onDelete = { }, inView = false,
                tips = run.targets, update = null, postponeUpdate = { }, downloadUpdate = { }, restartUpdate = { })
        }
    }
}

@Composable
private fun ExampleReader(app: PhaseApp, recording: Clip, palette: ReadingPalette, tip: Tip, lineTap: LineTap, run: GuideRun, wide: Boolean, small: Boolean, leave: () -> Unit) {
    val clip = remember(recording, tip) { if (tip == Tip.Listen) recording.copy(frames = 10L * SAMPLE_RATE) else recording }
    val words = stringArrayResource(R.array.example_words)
    val lines = remember(words.toList(), tip) {
        val long = tip == Tip.Minutes || tip == Tip.Pinch
        val count = if (long) TIMELINE_MIN_LINES * 2 else words.size
        val each = when { long -> clip.duration / count; tip == Tip.Listen -> 2.0; else -> 5.0 }
        List(count) { i -> Line(i * each, i * each + each * .8, words[i % words.size], id = i) }
    }
    val wave = remember { List(256) { .25f + .75f * abs(sin(it * .9f) * sin(it * .23f + 1)) } }
    val sheet = remember { ReaderSheet(mutableStateOf(ReaderPosition.Open), mutableStateOf(ReaderPosition.Open)) }
    val audio = remember { Silence() }
    val playback = remember(clip, audio) { ReaderPlayback(audio, clip.pcm, (clip.duration * 1000).toLong(), 0, 1f, { }, { }, { }, { }) }
    DisposableEffect(playback) { playback.open(0); onDispose { playback.close() } }
    fun showLine(request: SeekRequest, elapsed: Long, wasPlaying: Boolean = false) {
        val frame = guideLineFrame(request, elapsed, wasPlaying)
        playback.seek(frame.position)
        if (frame.playing) audio.play() else audio.pause()
    }
    val shown = remember { mutableFloatStateOf(1f) }
    val scope = rememberCoroutineScope()
    val zoom = remember(clip, scope) { WaveZoom(clip.duration, mutableStateOf(null), scope) }
    val part = zoom.part
    val inPart = remember(lines, part) { LineTimes(lines).inside(part).map(lines::get) }
    // In landscape the card covers the lower lines: start from the line to tap, so the next one stays in view too.
    val aboveCard = wide && tip == Tip.Listen
    val list = key(aboveCard) { rememberLazyListState(if (aboveCard) lit else 0) }
    val reveals = rememberSwipeRevealGroup(list, enabled = tip == Tip.Swipe)
    val timeline = if (tip == Tip.Minutes) rememberTranscriptTimeline(list, lines, clip.duration, 0) else null
    LaunchedEffect(zoom, list) { launch { zoom.settleAtRest() }; zoom.updateText({ false }) { list.requestScrollToItem(0) } }
    LaunchedEffect(timeline) { if (timeline != null) snapshotFlow { timeline.shown }.collect { if (!it) timeline.show() } }
    LaunchedEffect(timeline) {
        if (timeline != null) snapshotFlow { timeline.held to timeline.heldTime }.collect { (held, time) -> if (!held && time > 0) run.tried() }
    }
    LaunchedEffect(reveals) { snapshotFlow { reveals.isOpen }.collect { if (it) run.tried() } }
    LaunchedEffect(sheet) { snapshotFlow { sheet.position }.collect { if (it == ReaderPosition.Full) run.tried() } }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val density = LocalDensity.current
    LaunchedEffect(run) {
        val timing = when (tip) {
            Tip.Listen -> GuideTiming.Listen
            Tip.Swipe -> GuideTiming.Swipe
            Tip.Full -> GuideTiming.Full
            Tip.Minutes -> GuideTiming.Minutes
            Tip.Pinch -> GuideTiming.Pinch
            else -> return@LaunchedEffect
        }
        var acted = false
        var dragged = 0f
        var firstTrack = 0f
        val whole = zoom.live
        run.play(tip, timing, prepare = { if (tip == Tip.Listen || tip == Tip.Swipe) list.requestScrollToItem(lit) }) { step, spot ->
            val point = spot?.center
            when (tip) {
                Tip.Listen -> {
                    run.mark = point?.let { Fingers(it, step.alpha, step.down) }
                    if (step.released) {
                        if (!acted) { acted = true; run.lift = audio::pause }
                        showLine(lineSeek(lines[lit], lineTap, 0), (step.after * GUIDE_LISTEN_MILLIS).toLong())
                    }
                }
                Tip.Swipe -> {
                    run.mark = point?.let { Fingers(it + Offset(spot.width * if (rtl) -.2f else .2f, 0f), step.alpha, step.down) }
                    if (step.travel > 0f) run.swipe = step.travel
                }
                Tip.Full -> {
                    val handle = run.targets[tip]?.control?.center ?: point
                    run.mark = handle?.let { Fingers(it, step.alpha, step.down) }
                    if (step.released && !acted) { acted = true; sheet.settle(scope, ReaderPosition.Full) }
                }
                Tip.Minutes -> if (timeline != null) {
                    if (!acted && (step.down || step.released) && timeline.track > 0) {
                        firstTrack = timeline.track
                        val half = spot?.height?.div(2) ?: 0f
                        timeline.grab(timeline.pill(timeline.time, firstTrack, half))
                        run.lift = timeline::release
                        acted = true
                    }
                    val way = firstTrack * .65f * step.travel
                    if (run.lift != null) timeline.drag(way - dragged, firstTrack)
                    dragged = way
                    run.mark = point?.let { Fingers(it + Offset(0f, way), step.alpha, step.down) }
                    if (step.released) run.release()
                }
                Tip.Pinch -> {
                    val span = minOf((spot?.width ?: 0f) * .35f, with(density) { 64.dp.toPx() })
                    val reach = (.35f + .65f * step.travel) * span
                    val along = Offset(reach, -reach * .4f)
                    run.mark = point?.let { Fingers(it - along, step.alpha, step.down, it + along) }
                    if (!acted && (step.down || step.released)) { acted = true; zoom.hold(); run.lift = { zoom.release() } }
                    if (run.lift != null) zoom.pinch(pinched(whole, .5f, .5f, 1f + step.travel * 1.85f, clip.duration))
                    if (step.released) run.release()
                }
            }
        }
    }
    var audition by remember { mutableStateOf<Job?>(null) }
    fun stopAudition() { audition?.cancel(); audio.pause() }
    fun audition(request: SeekRequest, span: Long) {
        val wasPlaying = playback.playing
        stopAudition()
        audition = scope.launch {
            val moving = request.play || (request.keepPlayState && wasPlaying)
            if (moving && span > 0 && !motionOff()) {
                animate(0f, span.toFloat(), animationSpec = tween(span.toInt(), easing = LinearEasing)) { time, _ ->
                    showLine(request, time.toLong(), wasPlaying)
                }
            } else showLine(request, if (moving) span else 0L, wasPlaying)
            audio.pause()
        }
    }
    fun listen(line: Line) { run.tried(); audition(lineSeek(line, lineTap, 0), GUIDE_LISTEN_MILLIS) }
    val toggle: () -> Unit = {
        if (tip == Tip.Listen) {
            if (playback.playing) stopAudition() else {
                val start = playback.position.takeIf { it < playback.duration } ?: 0L
                audition(SeekRequest(start, play = true, serial = 0), playback.duration - start)
            }
        }
    }
    ReaderPlayer(app, clip, wave, closing = false, continued = true, arrived = true, request = null, initialPosition = 0, enabled = true, compact = small, wide = wide,
        palette, speed = 1f, onSpeed = { }, onPosition = { }, zoom = zoom, onSeek = ::stopAudition, onPinched = run::tried, reportError = { }, onSampleEnd = { },
        onBack = leave, onExport = null, menu = { NotebookIconButton(Glyph.More, R.string.more) { } }, tips = run.targets, shownPart = if (wide) PlayerPart.Whole else PlayerPart.Large,
        example = playback, onPlay = toggle) { _, player ->
        ReaderSheetLayout(wide, sheet, palette, { 1f }, 32.dp, shown, player, play = { ReaderPlayButton(playback.playing, true, it, sheet, shown, toggle) }) {
            SheetTop(wide, sheet, palette, run.targets) {
                if (!small || tip == Tip.Minutes) TimelineTabs(timeline, palette) { ReaderTabs(ReaderTab.Transcript, hasSummary = true) { } }
            }
            if (part != null) ZoomStrip(zoom, part, waveOnly = false, palette) { 0.0 }
            Box(Modifier.weight(1f).fillMaxWidth().then(if (timeline != null) Modifier.timelineTouch(timeline, true) { } else Modifier)) {
                LazyColumn(Modifier.fillMaxSize().graphicsLayer { alpha = zoom.veil.value }, list,
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = if (aboveCard) 176.dp else 16.dp)) {
                    itemsIndexed(inPart, key = { _, line -> line.id }) { i, line ->
                        val swipe = tip == Tip.Swipe && i == lit
                        val target = if (i == lit) Modifier.lineTips(run.targets, line, { listen(line) }, { }) else Modifier
                        TranscriptLineSwipe(reveals, palette.canvas, emptyList(), voices = 2, enabled = tip == Tip.Swipe, act = { },
                            onClick = { if (tip == Tip.Listen) listen(line) }, modifier = target,
                            reveal = if (swipe) ({ run.swipe }) else null) { actions, open ->
                            val foreground = if (swipe) actions.onGloballyPositioned { at ->
                                run.targets[tip]?.let { run.swipeShift = at.positionInRoot().x - it.control.left }
                            } else actions
                            TranscriptRow(line, palette, highlight = tip == Tip.Listen && playback.position / 1000.0 in line.start..line.end,
                                emptyList(), null, voices = false, speaker = null, me = false, bookmark = null, hasNote = false,
                                play = if (tip == Tip.Listen || tip == Tip.Swipe) open else null, longPress = null, modifier = foreground)
                        }
                    }
                }
                if (timeline != null) {
                    TimelineHandle(timeline, emptyList(), { 0L }, true, run::tried,
                        Modifier.align(AbsoluteAlignment.CenterRight).padding(top = 8.dp, bottom = 16.dp))
                    TimelinePillSpot(timeline, Modifier.align(AbsoluteAlignment.TopRight),
                        Modifier.tipTarget(run.targets, tip, stringResource(R.string.timeline_position)) { })
                }
            }
        }
    }
}

private const val lit = 1

private class Silence : ReaderAudio {
    private var listener: ReaderAudio.Listener? = null
    override var position = 0L
        private set
    override var playWhenReady = false
        private set
    override val state = ReaderAudio.State.Ready
    override fun open(position: Long, listener: ReaderAudio.Listener) { this.position = position; this.listener = listener }
    override fun seekTo(position: Long) { this.position = position }
    private fun playing(value: Boolean) {
        if (playWhenReady == value) return
        playWhenReady = value
        listener?.onStateChanged()
    }
    override fun play() = playing(true)
    override fun pause() = playing(false)
    override fun speed(speed: Float) = Unit
    override fun close() { playWhenReady = false; listener = null }
}
