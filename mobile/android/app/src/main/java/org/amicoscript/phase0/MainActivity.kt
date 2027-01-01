package org.amicoscript.phase0

import android.app.ActivityManager
import android.app.Service
import android.content.Intent
import android.icu.text.ListFormatter
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.core.content.edit
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val app get() = application as PhaseApp
    internal val updateDialog = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        app.updates.dialogResult(it.resultCode)
    }
    /** The first screen has its content. */
    internal var ready = false
    internal var recordButton: Rect? = null
    /** Where Record was tapped; a draft resumed from its card has none. */
    internal var recordFrom: Rect? = null
    internal var splashShown by mutableStateOf(false)
    internal var splashOnTop by mutableStateOf(false)
    /** The introduction continues from the launch screen, once that is gone. */
    internal var introducing = false
    internal var launched by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            val limit = SystemClock.uptimeMillis() + 2_000 // A slow library must not look like a frozen app.
            splash.setKeepOnScreenCondition { !ready && SystemClock.uptimeMillis() < limit }
            splash.setOnExitAnimationListener { launch ->
                splashShown = true
                splashOnTop = true
                val statusBar = ViewCompat.getRootWindowInsets(window.decorView)?.getInsets(WindowInsetsCompat.Type.statusBars())?.top ?: 0
                launch.close(recordButton.takeUnless { introducing }, statusBar, covering = { splashOnTop = it }, removed = { splashShown = false; launched = true })
            }
        }
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false // Our surfaces extend behind the system bars.
        receive(intent)
        setContent { Workbench(app) }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); receive(intent) }
    override fun onStart() {
        super.onStart()
        if (!app.visible) app.session.note(SessionEvent.Opened)
        app.visible = true
    }
    override fun onResume() {
        super.onResume()
        app.preparation.foreground()
        app.updates.foreground()
    }
    override fun onStop() {
        super.onStop()
        app.updates.stopListening()
        if (!isChangingConfigurations) {
            app.visible = false
            app.session.note(SessionEvent.Hidden)
            if (app.operation.value?.kind in readerWriting) app.readerGeneration.cancel()
            app.onHidden.values.toList().forEach { it() }
        }
    }

    private fun receive(incoming: Intent?) {
        if (incoming?.getBooleanExtra(EXTRA_MODELS, false) == true) {
            setIntent(Intent(this, MainActivity::class.java))
            app.modelsRequested.value = true
            return
        }
        if (incoming?.action != Intent.ACTION_SEND) return
        setIntent(Intent(this, MainActivity::class.java))
        val uri = runCatching {
            if (Build.VERSION.SDK_INT >= 33) incoming.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") incoming.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        }.getOrNull() ?: incoming.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
        if (uri == null) app.notice(NoticeKind.Error, R.string.shared_audio_missing)
        else importAudio(app, uri, Review.Shared)
    }
}

private fun importAudio(app: PhaseApp, uri: Uri, review: Review) {
    if (!app.importAudio(uri, review)) app.notice(NoticeKind.Info, R.string.import_busy)
}

private fun PhaseApp.command(type: Class<out Service>, id: String, action: String) {
    startService(Intent(this, type).setAction(action).putExtra(EXTRA_TOKEN, id))
}
/** True if it went in line. */
private fun PhaseApp.startRun(clip: Clip, model: String, run: Run?, language: String? = null): Boolean =
    transcribe(Waiting(clip.id, model, if (run == null) Waiting.Kind.New else Waiting.Kind.Resume, run?.id, language))

private data class Snapshot(val selection: Selection = Selection(), val models: List<Model> = emptyList(), val ready: Set<String> = emptySet(),
                            val packs: Map<String, PackStorage> = emptyMap(), val freeModelSpace: Long? = null,
                            val paces: Map<String, TranscriptionPace> = emptyMap(),
                            val clips: List<Clip> = emptyList(), val drafts: List<PendingDraft> = emptyList(),
                            val organization: LibraryOrganization = LibraryOrganization(),
                            val clip: Clip? = null, val runs: List<Run> = emptyList(), val run: Run? = null, val lines: List<Line> = emptyList(),
                            val readerModelReady: Boolean = false, val readerModelInstalled: Boolean = false, val readerModelRemovable: Boolean = false, val readerModelUnsupported: Int? = null,
                            val notes: ReaderNotes = ReaderNotes(), val people: List<String>? = null,
                            val speakers: SpeakerLabels? = null, val uncovered: UncoveredLanguage? = null, val moments: List<Moment> = emptyList(), val waveform: List<Float> = emptyList(),
                            val exampleEligible: Boolean = false, val loaded: Boolean = false, val loadFailed: Boolean = false)

/** Reads the animation on its own, so changing the icons never recomposes the screen halfway through it. */
@Composable
private fun MainActivity.StatusBarIcons(dark: Boolean, wipe: ThemeWipe? = null, blueBelow: () -> Boolean, onBlue: () -> Boolean) {
    val view = androidx.compose.ui.platform.LocalView.current
    val blue by rememberUpdatedState(onBlue)
    val darkTop by remember { derivedStateOf { blue() } }
    val below by rememberUpdatedState(blueBelow)
    val darkBottom by remember { derivedStateOf { below() } }
    // Read both while composing, even in dark: the launch screen leaves the light theme's icons behind, and only its end runs the effect again.
    val bottomDark = if (wipe?.coveringBottom == true) !dark else dark // While the picture still covers the bottom, its icons wait.
    val lightBottom = !darkBottom && !bottomDark
    val lightTop = !darkTop && !dark
    splashShown // The introduction is blue too, so there only the launch screen's end tells.
    SideEffect {
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = lightTop
            isAppearanceLightNavigationBars = lightBottom
        }
    }
}

/** What the open reader shows, kept while it shrinks back into the library. */
private class ReaderView(val state: Snapshot, val clip: Clip, val run: Run?, val line: Int?)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun MainActivity.Workbench(app: PhaseApp) {
    val preferences = app.preferences
    var appearance by rememberSaveable { mutableStateOf(Appearance.read(preferences.getString("appearance", null))) }
    var lineTap by rememberSaveable { mutableStateOf(LineTap.read(preferences.getString(LINE_TAP_KEY, null))) }
    val systemDark = isSystemInDarkTheme()
    val dark = when (appearance) { Appearance.System -> systemDark; Appearance.Light -> false; Appearance.Dark -> true }
    val themeWipe = rememberThemeWipe() // The theme change slides over the screen on a slant.
    val theme = if (dark) notebookDark else notebookLight
    val reading = remember(dark) { ReadingPalette(dark) }
    var welcomed by remember { mutableStateOf(preferences.getBoolean("welcomed", false)) }
    var notesSeen by remember { mutableStateOf(preferences.getInt("notesSeen", 0).takeIf { it > 0 }) }
    var whatsNew by rememberSaveable { mutableStateOf(false) }
    var guideTab by rememberSaveable { mutableStateOf(GuideTab.Do) }
    var guideFocus by rememberSaveable { mutableStateOf<Tip?>(null) }
    val settingsScroll = rememberScrollState()
    /** The entry of the guide on the example, over everything else. */
    var trying by rememberSaveable { mutableStateOf<Tip?>(null) }
    var inviteAnswered by remember { mutableStateOf(preferences.getBoolean("modelInviteAnswered", false)) }
    var voicesInviteAnswered by remember { mutableStateOf(preferences.getBoolean("voicesInviteAnswered", false)) }
    var page by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    var license by rememberSaveable { mutableStateOf(License.Project) }
    var diagnosticRun by rememberSaveable { mutableStateOf<String?>(null) }
    var wordTimings by rememberSaveable { mutableStateOf(preferences.getBoolean("benchmarkWordTimings", true)) }
    var onboardingModels by rememberSaveable { mutableStateOf(false) }
    var introduced by rememberSaveable { mutableStateOf(false) }
    var introModelId by rememberSaveable { mutableStateOf<String?>(null) }
    val intro = rememberSaveable(saver = Introduction.Saver) { Introduction() }
    var leavingIntroduction by remember { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    val query = rememberTextFieldState()
    val rev by app.revision.collectAsStateWithLifecycle()
    val wanted by app.selection.collectAsStateWithLifecycle()
    val op by app.operation.collectAsStateWithLifecycle()
    val transcription by app.transcription.collectAsStateWithLifecycle()
    val queue by app.transcriptionQueue.state.collectAsStateWithLifecycle()
    val importProgress by app.audioImport.progress.collectAsStateWithLifecycle()
    val importing = importProgress != null && importProgress?.clip == null
    val pausedDraft by app.pausedCapture.collectAsStateWithLifecycle()
    val notice by app.notices.collectAsStateWithLifecycle()
    val exampleAnswer by app.exampleAnswer.collectAsStateWithLifecycle()
    var preferredModel by rememberSaveable { mutableStateOf(preferences.getString("model", null).orEmpty()) }
    val preparation by app.preparation.state.collectAsStateWithLifecycle()
    var packID by rememberSaveable { mutableStateOf("") }
    var setup by rememberSaveable { mutableStateOf(false) }
    var transcribeNow by rememberSaveable { mutableStateOf(preferences.getBoolean(TRANSCRIBE_NOW, false)) }
    var queueOpen by rememberSaveable { mutableStateOf(false) }
    val libraryDialogs = rememberLibraryDialogs()
    var foldersView by rememberSaveable { mutableStateOf(preferences.getBoolean("libraryFolders", false)) }
    val modelDialogs = rememberModelDialogs()
    val repeat = rememberRetranscribeRequest()
    var repeatPreparation by rememberSaveable { mutableStateOf(false) }
    val voices = rememberVoicesRequest()
    // The recording that is waiting for the choice of a model. It is written as soon as that model is ready.
    var transcribeNext by rememberSaveable { mutableStateOf<String?>(null) }
    // The recording whose Summary tab opened the download: Back returns to that tab.
    var summaryClip by rememberSaveable { mutableStateOf<String?>(null) }
    val recording = rememberRecordingActions(this, app, rev) { libraryDialogs.filter.place?.folder }
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { uri -> importAudio(app, uri, Review.Imported) } }
    fun prepareModel(key: String, uri: Uri? = null) {
        if (app.preparation.state.value is Preparation.Working) return
        if (introduced && !welcomed && (!setup || onboardingModels)) introModelId = key
        repeatPreparation = !setup && repeat.clip != null
        if (transcribes(key) && !repeatPreparation) { app.transcriptionQueue.choose(key, transcribeNext); transcribeNext = null }
        app.preparation.start(key, uri)
        if (uri == null) recording.announceDownloads()
    }
    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && packID.isNotBlank()) prepareModel(packID, uri)
    }
    val readerModelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(app.readerGeneration::install)
    }
    fun pickPack(key: String) {
        if (app.preparation.state.value is Preparation.Working) return
        packID = key
        // Its test loads the model, so it cannot run beside another one.
        if (app.transcription.value != null) app.notice(NoticeKind.Info, R.string.import_busy)
        else modelPicker.launch(arrayOf("application/zip", "application/octet-stream"))
    }
    val exports = rememberExportDialogs(app)
    val backupSavePicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BACKUP_MIME)) { uri ->
        uri?.let(app::saveBackup)
    }
    val backupRestorePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(app::restoreBackup)
    }
    val state by produceState(Snapshot(), rev, wanted, setup) {
        value = withContext(Dispatchers.IO) {
            try {
                val clips = app.libraryClips().sortedWith(compareByDescending<Clip> { it.createdAt != null }.thenByDescending { it.createdAt })
                val clip = clips.firstOrNull { it.id == wanted.clip }
                val runs = clip?.let { app.journal.runsFor(it.id) }.orEmpty()
                val run = if (wanted.run != null) runs.firstOrNull { it.id == wanted.run } else runs.firstOrNull()
                val models = app.models
                // Always loaded, so Models opens complete; opening it only refreshes these.
                val packs = models.items.associate { it.id to models.storage(it) }
                val paces = if ((clip == null && !setup) || clip != null && clip.id == app.transcription.value?.clip) emptyMap() else models.items.filterNot(Model::speakers)
                    .mapNotNull { model -> app.journal.transcriptionPace(model)?.let { model.id to it } }.toMap()
                Snapshot(wanted, models = models.items, ready = packs.filterValues(PackStorage::ready).keys,
                    packs = packs, freeModelSpace = models.freeBytes(), paces = paces,
                    clips = clips, drafts = app.drafts.pending(), organization = app.journal.organization.snapshot(), clip = clip, runs = runs, run = run,
                    lines = run?.let { app.journal.lines(it.id) }.orEmpty(),
                    people = clip?.let { app.journal.people(it.id) }, speakers = run?.let { app.journal.speakers(it.id) }, uncovered = run?.let(app.journal::uncoveredLanguage),
                    moments = clip?.let { app.journal.moments(it.id) }.orEmpty(), waveform = clip?.let(app.clips::waveform).orEmpty(),
                    readerModelReady = app.readerModel.ready, readerModelInstalled = app.readerModel.installed, readerModelRemovable = app.readerModel.removable, readerModelUnsupported = app.readerModel.unsupportedReason,
                    notes = run?.takeIf(Run::done)?.let { app.journal.readerNotes(it.id) } ?: ReaderNotes(),
                    exampleEligible = app.canOfferExample(), loaded = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Snapshot(selection = wanted, loadFailed = true)
            }
        }
    }
    // Saved a window at a time, so the bar never shows more than what is written.
    val writing = if (transcription != null) transcription?.run else queue.unfinished?.run
    val written by produceState<Run?>(null, writing, rev) {
        value = writing?.let { id -> withContext(Dispatchers.IO) { runCatching { app.journal.run(id) }.getOrNull() } }
    }
    val known = remember(state.clips) { state.clips.mapTo(mutableSetOf(), Clip::id) }
    val status = remember(transcription, queue, state.ready, known, written) { transcriptionStatus(transcription, queue, state.ready, known, written) }
    /** A transcription asked for [clip] now goes in line. */
    fun waits(clip: String) = !queue.startsNow(clip, running = transcription != null)
    val selected = if (state.loaded) settled(wanted, state.selection, state.clip?.id, state.run?.id) else wanted
    val view = LocalView.current
    val locale = LocalConfiguration.current.locales[0]
    val working = preparation as? Preparation.Working
    val settingUpModel = op?.kind == READER_INSTALL || working?.online == false
    val clip = state.clip?.takeIf { it.id == selected.clip }
    val review = selected.review
    // A filter or selection must not hide the recording that was just added.
    val added by app.added.collectAsStateWithLifecycle()
    LaunchedEffect(added) { if (added != null) {
        libraryDialogs.filter = libraryDialogs.filter.copy(tags = emptyList()); libraryDialogs.picked = null
    } }
    // Among folders, wait in the one that holds it, also when the save sheet moves it.
    LaunchedEffect(state, wanted, added) {
        if (!state.loaded) return@LaunchedEffect
        libraryDialogs.filter = state.organization.kept(libraryDialogs.filter)
        val saved = if (wanted.review != null) wanted.clip else added
        if (foldersView && saved != null && state.clips.any { it.id == saved })
            libraryDialogs.filter = LibraryFilter(LibraryPlace(state.organization.folderOf[saved]))
    }
    val filter = libraryDialogs.filter
    val shown = remember(state.organization, filter) { if (state.loaded) state.organization.kept(filter) else filter }
    val visible = remember(state.clips, state.organization, shown) { state.clips.filter { state.organization.includes(shown, it.id) } }
    val marked = shownPicks(libraryDialogs.picked, visible.map(Clip::id))
    val navigation = NavigationState(loaded = state.loaded, loadFailed = state.loadFailed, wanted = wanted, selected = selected,
        clipLoaded = clip != null, operation = op, transcription = transcription, pausedDraft = pausedDraft != null, setup = setup, preparation = preparation,
        retranscribeClip = repeat.clip, retranscribePreparation = repeatPreparation, page = page, folder = shown.place,
        searching = searching, selecting = marked != null)
    val screen = navigation.screen
    val busy = navigation.busy
    val readerWork = navigation.readerWork
    fun readerProgress(vararg kinds: String) = op?.takeIf { it.kind in kinds }?.let { ReaderWork(it.message, it.fraction, !it.pausing, app.readerGeneration.writing.takeIf { _ -> it.kind == READER_SUMMARY }, app.readerGeneration::cancel) }
    val activeMic = navigation.activeMic
    val repeatOpen = navigation.repeatOpen
    val modelsOpen = navigation.modelsOpen
    val welcome = !welcomed && state.loaded && state.clips.isEmpty() && state.drafts.isEmpty() && state.ready.isEmpty() &&
        !modelsOpen && page == null && !navigation.recorder && !busy && notice == null
    // The introduction stays until it is left. Audio shared meanwhile goes first.
    val introducing = (leavingIntroduction || !welcomed && (welcome || introduced)) && wanted.clip == null && transcription == null && importProgress == null && (op == null || op?.kind == "model")
    val introShown = introducing && !modelsOpen
    val voicesShown = voices.downloading != null && voices.downloading == clip?.id && screen.place == Place.Reader
    // Android may open the app without a launch screen.
    val started by produceState(launched) { withTimeoutOrNull(900) { snapshotFlow { launched }.first { it } }; value = true }
    SideEffect { introduced = introducing && !welcomed; this@Workbench.introducing = introShown }
    val entries = rememberLibraryEntries(app, state.clips, rev, navigation.library)
    // Each folder opens from its top, while the library and its folders keep their place.
    val allList = rememberLazyListState()
    val foldersList = rememberLazyListState()
    val libraryList = key(shown.place) { rememberLazyListState() }.takeIf { shown.place != null } ?: allList
    val showRecord = navigation.showRecord
    val run = state.run?.takeIf { it.clip == clip?.id && (selected.run == null || it.id == selected.run) }
    val showUpdate = screen.place == Place.Library && started && !splashShown && !introducing &&
        !searching && review == null && shown.place == null
    // Nothing moves the lit control: the card waits for the tip to close.
    val tips = rememberTipLight()
    val tipPlace = when (screen.place) {
        Place.Loading -> null
        Place.Library -> "library"
        Place.Reader -> "reader-${selected.clip}"
        else -> ""
    }
    val lit = tips.lit.takeIf { tips.visit.place == tipPlace }
    val update = if (showUpdate && lit == null) app.updates.card(busy || transcription != null || importing || working != null || pausedDraft != null) else null
    val canOpenUpdate by rememberUpdatedState(showUpdate && marked == null)
    val motion = rememberScreenMotion(screen) { recordFrom.also { if (screen.place == Place.Recorder) recordFrom = null } }
    val uncovered by remember { derivedStateOf { motion.cover <= 0f } }
    val kept = remember { arrayOfNulls<ReaderView>(1) }
    val keptSaved = remember { arrayOfNulls<Snapshot>(1) }
    if (screen.place == Place.Reader && clip != null) kept[0] = ReaderView(state, clip, run, selected.line)
    val readerView = kept[0].takeIf { screen.place == Place.Reader || (motion.closing && !uncovered) }
    val readerSheet = readerView?.let { view -> key(view.clip.id, view.run?.id) {
        val position = rememberSaveable { mutableStateOf(ReaderPosition.Open) }
        val beforeFull = rememberSaveable { mutableStateOf(ReaderPosition.Open) }
        remember { ReaderSheet(position, beforeFull) }
    } }
    val wide = phoneLandscape()
    val statusBar = WindowInsets.statusBars.getTop(LocalDensity.current).toFloat()
    val fullReader by remember(wide, screen.place, readerSheet) { derivedStateOf {
        !wide && screen.place == Place.Reader && readerSheet?.displayed == true && readerSheet.full
    } }
    // The sheet climbs through the status bar on its way to full screen. The icons change when it is halfway.
    val climbingSheet = readerSheet.takeIf { !wide && screen.place == Place.Reader && it?.displayed == true }
    val sheetBehindIcons by remember(climbingSheet, statusBar) { derivedStateOf {
        climbingSheet != null && sheetEdge(climbingSheet.offset, climbingSheet.rise, statusBar) <= -statusBar / 2
    } }
    val modelChoices = remember(state.models) { state.models.inGuideOrder() }
    val transcriptionModels = remember(modelChoices) { modelChoices.filterNot(Model::speakers) }
    val totalMemory = remember {
        ActivityManager.MemoryInfo().also { getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.totalMem
    }
    val recommendedModel = remember(transcriptionModels, state.freeModelSpace) {
        val base = transcriptionModels.firstOrNull { it.guide == ModelGuide.Base }
        val parakeet = transcriptionModels.firstOrNull { it.guide == ModelGuide.Parakeet }
        val free = state.freeModelSpace
        if (free != null && base != null && parakeet != null && recommendedModelGuide(totalMemory, free, base.bytes, parakeet.bytes) == ModelGuide.Parakeet)
            parakeet else base
    }
    val smallestModelBytes = remember(transcriptionModels) { transcriptionModels.minOfOrNull(Model::bytes) }
    val preparingModel = state.models.firstOrNull { it.id == preparation?.key } ?: ReaderModel.PACK.takeIf { preparation?.key == READER_MODEL }
    val introPreparation = preparation?.takeIf { it.key == introModelId }
    val modelScene = screen.place == Place.Models && preparingModel != null
    val preferred = transcriptionModels.firstOrNull { it.id == preferredModel }
    val preferredReady = preferred?.takeIf { it.id in state.ready }
    val runModel = state.models.firstOrNull { it.id == run?.model }
    val resumable = run != null && !run.done && run.revision == runModel?.revision && run.version == CHECKPOINT_VERSION
    fun rememberModel(key: String) {
        preferredModel = key
        preferences.edit { putString("model", key) }
    }
    fun selectPrepared(key: String) {
        rememberModel(key)
        app.transcriptionQueue.choose(key, transcribeNext)
        transcribeNext = null
        app.changed()
        setup = false
        onboardingModels = false
    }
    fun markNotesSeen() {
        notesSeen = BuildConfig.VERSION_CODE
        preferences.edit { putInt("notesSeen", BuildConfig.VERSION_CODE) }
    }
    fun finishIntroduction() {
        markNotesSeen()
        welcomed = true
        introduced = false
        preferences.edit { putBoolean("welcomed", true) }
    }
    fun completeIntroModel(key: String) {
        introModelId = key
        selectPrepared(key)
        intro.modelReady()
    }
    fun leaveIntroduction() {
        if (leavingIntroduction) return
        leavingIntroduction = true
        finishIntroduction()
    }
    LaunchedEffect(intro) { intro.run() }
    LaunchedEffect(leavingIntroduction) {
        if (!leavingIntroduction) return@LaunchedEffect
        app.preparation.clear() // Later, after a failed download.
        intro.leave { recordButton != null }
        introModelId = null
        leavingIntroduction = false
    }
    fun answerInvite() {
        inviteAnswered = true
        preferences.edit { putBoolean("modelInviteAnswered", true) }
    }
    fun openRetranscribe(clip: Clip, run: Run) {
        if (!run.isExample) answerInvite() // The example doesn't use up the invitation for a real transcription.
        repeat.open(clip.id, if (run.isExample) null else preferredReady?.id ?: run.model)
    }
    fun tryAnotherModel(clip: Clip, run: Run) {
        answerInvite()
        repeat.open(clip.id, recommendedModel?.id?.takeIf { it != run.model && recommendedModel.guide == ModelGuide.Parakeet })
    }
    fun tryModelFor(clip: Clip, language: String) = repeat.open(clip.id, modelReading(language, transcriptionModels.map(Model::id), roomy = recommendedModel?.guide == ModelGuide.Parakeet))
    fun closeLanguageNotice(run: Run) {
        app.main.launch {
            withContext(Dispatchers.IO) { runCatching { app.journal.closeLanguageNotice(run.id) } }
            app.changed()
        }
    }
    LaunchedEffect(wanted.clip) { if (wanted.clip != summaryClip) summaryClip = null }
    fun answerVoicesInvite() {
        voicesInviteAnswered = true
        preferences.edit { putBoolean("voicesInviteAnswered", true) }
    }
    /** Says what happened when the screen stays as it was. */
    fun noticeQueued(clip: Clip) {
        val line = transcriptionStatus(app.transcription.value, app.transcriptionQueue.state.value, state.ready, known)
        val place = line.place(clip.id) ?: return
        app.notice(NoticeKind.Info, if (line.paused) getString(R.string.queue_starts_on_resume) else resources.placeInLine(place))
    }
    fun separateVoices(clip: Clip, run: Run) {
        if (app.transcribe(Waiting(clip.id, SPEAKER_MODEL, Waiting.Kind.Voices, run.id))) noticeQueued(clip)
    }
    fun downloadVoices(clip: Clip) {
        prepareModel(SPEAKER_MODEL) // Before the scene opens, so it never finds nothing to wait for.
        voices.download(clip.id)
    }
    fun askForVoices(clip: Clip, run: Run) {
        answerVoicesInvite() // Whoever finds the menu entry needs no invitation.
        when {
            SPEAKER_MODEL in state.ready -> separateVoices(clip, run)
            working?.key == SPEAKER_MODEL -> voices.download(clip.id) // Already on its way: back to the scene.
            else -> voices.ask(clip.id)
        }
    }
    LaunchedEffect(wanted.clip, setup) {
        if (setup || (voices.asking ?: voices.downloading) != wanted.clip) voices.close()
    }
    // Whoever stayed gets the voices right away. Whoever went back to the text is not interrupted.
    LaunchedEffect(voices.downloading, preparation, state.loaded, state.run?.id, busy) {
        val waiting = voices.downloading ?: return@LaunchedEffect
        if (app.preparation.state.value != null || !state.loaded || busy) return@LaunchedEffect
        val ready = withContext(Dispatchers.IO) { runCatching { app.pack(SPEAKER_MODEL)?.let(app.store(SPEAKER_MODEL)::ready) }.getOrNull() == true }
        val finished = run?.takeIf { it.done }
        voices.close()
        if (ready && clip?.id == waiting && finished != null) separateVoices(clip, finished)
    }
    LaunchedEffect(selected.clip, review) {
        if (repeat.clip != null && !repeatOpen) {
            if (repeatPreparation) app.preparation.clear()
            repeatPreparation = false
            repeat.close()
        }
    }
    LaunchedEffect(preparation) {
        (preparation as? Preparation.Ready)?.let {
            val introModel = introduced && !welcomed && it.key == introModelId
            if (introModel) completeIntroModel(it.key)
            else if (transcribes(it.key)) {
                if (repeatOpen && repeatPreparation && !setup) repeat.chooseModel(it.key) else selectPrepared(it.key)
            }
            // Opened from a transcript: back to it, where the summary can now be generated.
            if (it.key == READER_MODEL && wanted.clip != null) setup = false
            app.preparation.clear()
            // The drawer already marks its downloaded model ready when it reopens.
            if (!repeatOpen && !introModel) app.pack(it.key)?.let { model ->
                if (!model.speakers) app.notice(NoticeKind.Success, R.string.model_now_ready, model.displayName)
                else if (voices.downloading == null) app.notice(NoticeKind.Success, R.string.voices_ready)
            }
        }
    }
    LaunchedEffect(preparation, preparingModel, introShown, introduced, introModelId, state.loaded, state.loadFailed, state.ready) {
        if (!introduced || welcomed || introModelId == null) return@LaunchedEffect
        when {
            introPreparation is Preparation.Working && introShown && preparingModel != null -> {
                if (intro.step == Step.Model) { intro.go(Step.Download); intro.settled() }
                intro.downloaded(introPreparation.fractionOf(preparingModel))
            }
            // Without a connection it can fail before the download ever shows.
            introPreparation is Preparation.Failed && introShown && intro.step == Step.Model -> intro.go(Step.Download)
            preparation == null && (state.loaded || state.loadFailed) && intro.step != Step.Ready -> {
                // The in-memory attempt is gone after process death. The installed pack is not.
                val key = introModelId
                if (key != null && key in state.ready) completeIntroModel(key)
                else if (intro.step == Step.Download) intro.go(Step.Model)
            }
        }
    }
    fun leaveModels() {
        if (onboardingModels && introduced && working?.online == true) leaveIntroduction()
        if (repeatPreparation) { repeatPreparation = false; repeat.close() }
        setup = false
        onboardingModels = false
        transcribeNext = null
        app.preparation.clear()
    }
    val arriving = working?.takeIf { it.online && !it.canceling && transcribes(it.key) }
    // Android closed the app during the first download: the introduction starts again, but shows the one already running.
    LaunchedEffect(introduced, welcomed, arriving?.key) {
        if (introduced && !welcomed && introModelId == null) introModelId = arriving?.key
    }
    // Asking for a model from a recording means asking for its text.
    fun chooseModelFor(clip: Clip) {
        if (arriving != null) app.transcriptionQueue.choose(arriving.key, clip.id) else transcribeNext = clip.id
        setup = true
    }
    val modelsRequested by app.modelsRequested.collectAsStateWithLifecycle()
    LaunchedEffect(modelsRequested, busy, introShown, state.loaded) {
        if (!modelsRequested || busy || !state.loaded) return@LaunchedEffect
        if (!introShown) { page = null; setup = true }
        app.modelsRequested.value = false
    }
    // Whoever left the download screen learns here that it stopped, even with notifications off.
    LaunchedEffect(preparation) {
        val failed = preparation as? Preparation.Failed ?: return@LaunchedEffect
        if (!introShown && !modelsOpen && !modelsRequested && voices.downloading == null) app.pack(failed.key)?.let { model ->
            app.notice(NoticeKind.Error, R.string.model_not_ready, if (model.speakers) getString(R.string.speaker_model) else model.displayName)
        }
    }
    fun screenBack() = ScreenBackState(busy, readerWork, preparation.takeIf { screen.place == Place.Models },
        setup, onboardingModels, page, diagnosticRun != null, op.isBackup())
    fun performBack(outcome: BackOutcome?) {
        when (outcome) {
            null, BackOutcome.Stay -> Unit
            BackOutcome.LeaveFolder -> libraryDialogs.filter = LibraryFilter()
            BackOutcome.ClearRecording -> app.selection.value = Selection()
            BackOutcome.LeavePaused -> app.pausedCapture.value = null
            is BackOutcome.Mic -> app.command(CaptureService::class.java, outcome.id, outcome.command)
            BackOutcome.CancelReaderWork -> app.readerGeneration.cancel()
            BackOutcome.CancelPreparation -> app.preparation.cancel()
            BackOutcome.ClearPreparation -> app.preparation.clear()
            BackOutcome.ClearPreparationAndLeaveModels -> { app.preparation.clear(); leaveModels() }
            BackOutcome.LeaveModels -> leaveModels()
            BackOutcome.CloseRecordingDiagnostics -> { page = null; diagnosticRun = null }
            is BackOutcome.Settings -> {
                if (page == SettingsPage.Guide) guideFocus = null
                page = outcome.page
            }
        }
    }
    val back: () -> Unit = { performBack(screenBack().outcome()) }
    val captureRequests = recording.requests
    fun discardMic(frames: Long) {
        val mic = op?.takeIf { it.kind == "mic" && !it.pausing }
        if (mic != null && captureRequests.captureID == null && frames < 5 * SAMPLE_RATE) app.command(CaptureService::class.java, mic.id, DISCARD)
        else if (mic != null) captureRequests.discardCaptureToken = mic.id
        else if (!busy) captureRequests.discardDraftID = pausedDraft?.id
    }
    val gestures = rememberCoroutineScope()
    PredictiveBackHandler(navigation.handlesPredictiveBack) { gesture ->
        val preview = previewsLibraryOnBack(screen, searching, busy, preparation.takeIf { modelsOpen }) && !motionOff()
        try {
            gesture.collect { if (preview) motion.previewBack(it.progress) }
            performBack(screenBack().systemOutcome())
        } catch (canceled: CancellationException) {
            if (preview) gestures.launch { motion.cancelBack() }
            throw canceled
        }
    }
    BackHandler(navigation.folderBack != null) { performBack(navigation.folderBack) }
    var savedBlue by remember { mutableStateOf(false) }
    var raisedClip by rememberSaveable { mutableStateOf<String?>(null) }
    var recorderWave by remember { mutableStateOf<Rect?>(null) }
    // The example can show the tour, but adding it isn't an import or a transcription the user made.
    val ownClips = remember(state.clips) { state.clips.filter { it.id != EXAMPLE_CLIP } }
    val transcripts = entries?.count { it.clip.id != EXAMPLE_CLIP && it.run?.done == true }
    LaunchedEffect(ownClips, state.organization, transcripts) {
        usedTips(ownClips.any { it.imported }, state.organization.folders.size, transcripts ?: 0).forEach(preferences::markTipUsed)
    }
    val snackbar = remember { SnackbarHostState() }
    val noticeParts: NoticeParts = remember { mutableStateMapOf() }
    val focused = LocalWindowInfo.current.isWindowFocused
    val atTop by remember { derivedStateOf { allList.firstVisibleItemIndex == 0 && allList.firstVisibleItemScrollOffset == 0 } }
    val still by remember { derivedStateOf { motion.still } }
    val calm = tipsCalm(focused, started && !splashShown, still, notice = notice != null || snackbar.currentSnackbarData != null)
    val asking = libraryDialogs.asking || captureRequests.asking
    SideEffect { app.awaitsImport = navigation.awaitsImport(asking = asking || queueOpen || trying != null) }
    val interrupted = whatsNew || voices.open || unseenNotes(BuildConfig.VERSION_CODE, notesSeen, welcomed) != null || asking
    val libraryFree = libraryFreeForNews(showRecord && importProgress == null, uncovered, introducing, asking)
    val exampleWindow = ExampleOfferWindow(eligible = state.exampleEligible && exampleAnswer != ExampleAnswer.Answered,
        welcomed = welcomed, empty = state.clips.isEmpty() && state.drafts.isEmpty(),
        library = state.loaded && screen.place == Place.Library && wanted.clip == null && !busy && importProgress == null && !searching && marked == null && shown == LibraryFilter(),
        interrupted = interrupted || introducing || trying != null || lit != null || update != null)
    var exampleOpened by remember { mutableStateOf(false) }
    val exampleReady = exampleWindow.ready(libraryFree, calm && atTop, preparation)
    LaunchedEffect(exampleWindow.available, exampleReady) {
        if (!exampleWindow.available) exampleOpened = false
        else if (exampleReady) exampleOpened = true
    }
    // The question owns its window until the selected reader is ready behind it and the sheet has animated away.
    val openingExample = exampleAnswer as? ExampleAnswer.Opening
    var exampleReplaced by remember(openingExample) { mutableStateOf(false) }
    LaunchedEffect(openingExample, wanted) {
        // Observe the current selection after both app flows have had a chance to deliver their updates.
        if (openingExample != null) exampleReplaced = app.selection.value != openingExample.selection
    }
    val exampleLoad = openingExample?.readerLoad(state.selection, state.clip?.id, state.run?.id, state.loadFailed, exampleReplaced)
    val examplePresentation = exampleWindow.presentation(exampleOpened, exampleAnswer, exampleLoad)
    val showExample = examplePresentation != ExampleOfferPresentation.Hidden
    var exampleFocused by remember { mutableStateOf(false) }
    val tipsNow = tipsAllowed(introducing, working = op != null || transcription != null || importProgress != null || pausedDraft != null, interrupted = interrupted || showExample || exampleReady)
    tips.Watch(preferences, tipPlace,
        due = when {
            !tipsNow || !state.loaded -> emptyList()
            // Only where its control is: the top of the whole list.
            screen.place == Place.Library -> if (entries == null || update != null || review != null || searching || foldersView || filter != LibraryFilter() || marked != null || !atTop) emptyList()
                else listOfNotNull(libraryTip(preferences.doneTips() + usedTips(ownClips.any { it.imported }, state.organization.folders.size),
                    ownClips.size, ownClips.count { !it.imported }, state.organization.folders.size))
            screen.place == Place.Reader && clip != null && selected.line == null && summaryClip != clip.id && transcripts != null ->
                readerTips(preferences.doneTips() + usedTips(false, 0, transcripts), clip.duration, run?.done == true && state.lines.isNotEmpty(), wide)
            else -> emptyList()
        },
        calm = calm, allowed = tipsNow)
    val canShowNotice = canShowWorkbenchNotice(if (showExample) exampleFocused else focused, page, introShown) &&
        !voicesShown && lit == null && trying == null
    val noticeHost: @Composable (Modifier) -> Unit = { modifier ->
        SnackbarHost(snackbar, modifier) { data -> NotebookSnackbar(data, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
    }
    val duplicateNotice = notice?.duplicates(page.takeIf { screen.place == Place.Settings }) == true
    LaunchedEffect(notice, canShowNotice, duplicateNotice) {
        // Match the notice stream: a newer message replaces the current one. Wait while a dialog has focus.
        val current = notice ?: return@LaunchedEffect
        if (!canShowNotice && !duplicateNotice) return@LaunchedEffect
        if (!duplicateNotice) snackbar.showNotice(current)
        app.notices.compareAndSet(current, null)
    }
    val canShowNews = canOfferWhatsNew(libraryFree && !showExample, started, splashShown, focused)
    LaunchedEffect(canShowNews) {
        if (!canShowNews) return@LaunchedEffect
        if (unseenNotes(BuildConfig.VERSION_CODE, notesSeen, welcomed) != null) whatsNew = true
        // Shared audio can come before the introduction, which then never shows: the next update must still find a version.
        else if (notesSeen == null) markNotesSeen()
    }
    val watched = screen.place == Place.Transcribing || settingUpModel
    DisposableEffect(view, watched) {
        view.keepScreenOn = watched
        onDispose { view.keepScreenOn = false }
    }
    SideEffect { if (state.loaded || state.loadFailed) ready = true }
    StatusBarIcons(dark, themeWipe, blueBelow = { trying == null && (splashShown || voicesShown || lit != null || modelScene || motion.blueAtBottom || page == SettingsPage.Welcome || (introShown && intro.timeline[Part.Close] < .1f)) }) { trying == null && (splashOnTop || voicesShown || lit != null || modelScene || page == SettingsPage.Welcome || (introShown && intro.timeline[Part.Close] < .85f) || motion.blueAtTop || (motion.cover > .1f && !sheetBehindIcons) || motion.listening > .5f || (screen.place == Place.Saved && savedBlue)) }

    MaterialTheme(theme, typography = notebookType, shapes = notebookShapes) {
        val insets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
        val playbackBottom = maxOf(8.dp, 32.dp - insets.asPaddingValues().calculateBottomPadding())
        Scaffold(modifier = Modifier.themeWipe(themeWipe).imePadding().onFirstTouch(tips::touched).then(if (introShown || voicesShown || page == SettingsPage.Welcome || trying != null || lit != null) Modifier.clearAndSetSemantics { } else Modifier), contentWindowInsets = insets, containerColor = if (modelScene) reading.field else theme.surface, contentColor = theme.onSurface,
            snackbarHost = {
                val controls = if (fullReader) maxOf(playbackBottom + readerPlaybackSize,
                    with(LocalDensity.current) { (readerSheet?.controlsHeight ?: 0).toDp() }) + 6.dp else 0.dp
                if (!showExample) noticeHost(Modifier.noticePlace(noticeParts, insets).widthIn(max = 680.dp).fillMaxWidth().padding(bottom = controls))
            },
            floatingActionButtonPosition = FabPosition.Center,
            floatingActionButton = {
                Box(Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(end = 16.dp), contentAlignment = Alignment.CenterEnd) {
                    AnimatedVisibility(showRecord, enter = fadeIn(tween(180)) + scaleIn(tween(220), .8f), exit = fadeOut(tween(100)) + scaleOut(tween(100), .9f)) {
                        DisposableEffect(Unit) { onDispose { recordButton = null } }
                        // Its own entrance scales it around the centre, so take the size from the layout.
                        val touch = remember { MutableInteractionSource() }
                        ExtendedFloatingActionButton(interactionSource = touch, onClick = { if (showRecord) { recordFrom = recordButton; recording.capture(null) } }, modifier = Modifier.onGloballyPositioned {
                            val size = it.size.toSize()
                            recordButton = Rect(it.boundsInRoot().center - size.center, size)
                        }, shape = CircleShape, containerColor = cobalt, contentColor = Color.White) {
                            NotebookIcon(Glyph.Mic, Modifier.iconTouch(Glyph.Mic, touch))
                            Spacer(Modifier.width(12.dp))
                            Text(stringResource(R.string.record))
                        }
                    }
                }
            },
            topBar = {
                val title = when {
                    modelsOpen && preparation != null -> stringResource(R.string.model_preparation)
                    modelsOpen -> stringResource(R.string.models)
                    page == SettingsPage.License -> license.label()
                    else -> page?.let { stringResource(it.title) }
                }
                // key(dark) remounts the bar on a theme flip: its container colour snaps with the theme, while its own spring still eases modelScene in and out.
                if (title != null) key(dark) { TopAppBar(title = { Text(title, Modifier.semantics { heading() }) }, colors = if (modelScene)
                    TopAppBarDefaults.topAppBarColors(containerColor = reading.field, titleContentColor = Color.White, navigationIconContentColor = Color.White)
                    else TopAppBarDefaults.topAppBarColors(), navigationIcon = {
                    NotebookIconButton(Glyph.Back, R.string.back, screenBack().enabled, back)
                }) } else Spacer(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).drawBehind {
                    drawRect(reading.field, alpha = motion.listening)
                    drawRect(reading.field, size = size.copy(height = size.height * (motion.cover / .12f).coerceIn(0f, 1f))) // The player follows it down.
                    climbingSheet?.let { sheet ->
                        val top = size.height + sheetEdge(sheet.offset, sheet.rise, size.height)
                        if (top < size.height) drawSheet(reading.canvas, top, top)
                    }
                })
            }
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = if (wide) Dp.Unspecified else 680.dp).fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    // The library waits under the reader, so going back has nothing to build. A search stays out: its back button would answer first.
                    if (screen.place == Place.Library || motion.spreadingOverLibrary || (screen.place == Place.Reader && !searching)) Column(motion.entrance(Modifier.widthIn(max = 680.dp).fillMaxSize())
                        .graphicsLayer { alpha = if (motion.cover >= 1f) 0f else 1f }
                        .then(if (screen.place != Place.Library) Modifier.clearAndSetSemantics { } else Modifier)) {
                        NotebookLibrary(app, state.clips, visible, entries, libraryList, foldersList, state.drafts, added, { app.added.value = null }, busy || review != null, recording.asrControls && recording.micControls,
                            searching && review == null, query, onSearch = { searching = it; if (!it) query.clearText() },
                            onOpen = { app.selection.value = status.opening(it.onTranscription(app.transcription.value)) },
                            onImport = { importPicker.launch(arrayOf("audio/*", "application/ogg")) }, onModels = { setup = true },
                            onSettings = {
                                gestures.launch { settingsScroll.scrollTo(0) }
                                page = SettingsPage.Home
                            }, onNotifications = recording.notifications,
                            resumeDraft = { recordFrom = null; recording.capture(it) }, saveDraft = { app.saveDraft(it) }, discardDraft = { captureRequests.discardDraftID = it },
                            organization = state.organization, filter = shown, onFilter = { libraryDialogs.filtering = true }, onTag = {
                                libraryDialogs.filter = shown.toggle(it)
                                if (foldersView && libraryDialogs.filter == LibraryFilter()) libraryDialogs.picked = null // Back among the folders, with nothing to select.
                            },
                            folders = foldersView, onFolders = { foldersView = it; preferences.edit { putBoolean("libraryFolders", it) } }, onPlace = { libraryDialogs.filter = LibraryFilter(it) },
                            onOrganize = { libraryDialogs.organizing = it }, picked = marked, onPick = { libraryDialogs.picked = it },
                            onRename = { libraryDialogs.rename(it) }, onDelete = { libraryDialogs.deleteIDs = it }, inView = started && !splashShown && !introShown,
                            tips = tips.targets, update = update, postponeUpdate = app.updates::postpone,
                            downloadUpdate = { app.updates.download(updateDialog) { canOpenUpdate && hasWindowFocus() } },
                            restartUpdate = { if (canOpenUpdate && hasWindowFocus()) app.updates.restart() },
                            allowSettingsWhileBusy = op.isBackup(), status = status, onQueue = { queueOpen = true },
                            importing = importProgress?.row(entries.orEmpty().map { it.clip.id }), cancelImport = app.audioImport::cancel)
                    }
                    if (screen.place != Place.Library && screen.place != Place.Reader) Column(motion.entrance(Modifier
                        .graphicsLayer { alpha = if (motion.spreadingOverLibrary) 0f else 1f }
                        .widthIn(max = if (modelScene || screen.place == Place.Recorder || screen.place == Place.Saved || screen.place == Place.Transcribing) Dp.Unspecified else 680.dp).fillMaxSize())) {
                    when (screen.place) {
                        Place.Recorder -> {
                            val recorded = app.recordedFrames.collectAsStateWithLifecycle()
                            val frames = { if (activeMic) recorded.value else pausedDraft?.frames ?: 0L }
                            val live by app.micLive.collectAsStateWithLifecycle()
                            val recorderBack: () -> Unit = { performBack(navigation.recorderBack(op, app.micLive.value, captureRequests.captureID != null)) }
                            BackHandler(onBack = recorderBack)
                            Recorder(activeMic, live && activeMic, op?.pausing == true, busy && !activeMic,
                                frames, app.levels, { recorderWave = it }, noticeParts, pausedDraft?.canResume ?: true,
                                back = recorderBack.takeUnless { activeMic },
                                pause = { op?.let { app.command(CaptureService::class.java, it.id, PAUSE) } },
                                resume = { pausedDraft?.let { recording.capture(it.id) } }, discard = { discardMic(frames()) },
                                save = {
                                    if (activeMic) op?.let { app.command(CaptureService::class.java, it.id, SAVE) }
                                    else pausedDraft?.let { app.saveDraft(it.id, now = true) }
                                })
                        }
                        Place.Models -> {
                            val attempt = preparation
                            val candidate = preparingModel
                            if (candidate != null && attempt != null) ModelPreparationScreen(candidate, attempt, reading,
                                cancel = app.preparation::cancel,
                                retry = { if ((attempt as? Preparation.Failed)?.online == true) prepareModel(candidate.id) else pickPack(candidate.id) },
                                later = back, mobileData = app.preparation::useMobileData)
                            else NotebookModels(if (onboardingModels) transcriptionModels else modelChoices,
                                state.packs, state.paces, state.freeModelSpace, !busy && state.freeModelSpace != null, preferredModel, recommendedModel?.id,
                                download = { prepareModel(it.id) }, install = { pickPack(it.id) },
                                select = { if (onboardingModels && introduced) completeIntroModel(it.id) else selectPrepared(it.id) },
                                remove = { modelDialogs.removeModelID = it.id }, later = if (onboardingModels && !busy) ({ if (introduced) finishIntroduction(); leaveModels() }) else null,
                                readerModel = if (setup && !onboardingModels) ({
                                    val copying = readerProgress(READER_INSTALL)
                                    if (copying != null) ReaderWorkRow(copying, stringResource(R.string.reader_model_title)) else ReaderModelRow(state.readerModelUnsupported, state.readerModelInstalled, state.readerModelRemovable, !busy, download = { prepareModel(READER_MODEL) }, install = { readerModelPicker.launch(arrayOf("*/*")) },
                                        remove = { modelDialogs.removeReaderModel = true }, linkFailed = { app.notice(NoticeKind.Error, R.string.external_link_failed) })
                                }) else null)
                        }
                        Place.Settings -> key(page, license) {
                            when (page) {
                                SettingsPage.Home -> NotebookSettings(appearance, choose = {
                                    themeWipe.wipe(it, dark, systemDark) {
                                        appearance = it
                                        preferences.edit { putString("appearance", it.name) }
                                    }
                                }, lineTap = lineTap, go = {
                                    if (it == SettingsPage.Backup) app.openBackupPage()
                                    if (it == SettingsPage.Guide) { guideFocus = null; guideTab = GuideTab.Do }
                                    diagnosticRun = null; page = it
                                }, transcribeNow = transcribeNow, changeTranscribeNow = {
                                    transcribeNow = it
                                    preferences.edit { putBoolean(TRANSCRIBE_NOW, it) }
                                }, models = { setup = true }, notifications = recording.notifications, scroll = settingsScroll, transcribeHelp = {
                                    guideTab = GuideTab.Do
                                    guideFocus = Tip.TranscribeNow
                                    page = SettingsPage.Guide
                                }, backup = if (op.isBackup()) app.backupProgress else null)
                                SettingsPage.LineTap -> NotebookLineTap(lineTap, choose = {
                                    lineTap = it
                                    preferences.edit { putString(LINE_TAP_KEY, it.name) }
                                }, help = { trying = Tip.Listen })
                                SettingsPage.Backup -> BackupPage(app, state.clips.size, rev, op, occupied = transcription != null || importing,
                                    save = { backupSavePicker.launch(getString(R.string.backup_filename, java.time.LocalDate.now().toString())) },
                                    restore = { backupRestorePicker.launch(arrayOf(BACKUP_MIME, "application/x-zip-compressed", "application/octet-stream")) },
                                    library = {
                                        libraryDialogs.filter = LibraryFilter()
                                        libraryDialogs.picked = null
                                        foldersView = false
                                        searching = false
                                        query.clearText()
                                        app.selection.value = Selection()
                                        page = null
                                    })
                                SettingsPage.About -> NotebookAbout(state.models, { page = SettingsPage.Licenses },
                                    diagnostics = {
                                        diagnosticRun = null
                                        page = SettingsPage.Diagnostics
                                    },
                                    report = {
                                        app.main.launch {
                                            val email = app.problemEmail()
                                            if (runCatching { startActivity(email) }.isFailure)
                                                app.notice(NoticeKind.Error, R.string.report_failed, SUPPORT_EMAIL)
                                        }
                                    },
                                    linkFailed = { app.notice(NoticeKind.Error, R.string.external_link_failed) })
                                SettingsPage.Guide -> NotebookGuide(BuildConfig.VERSION_CODE, guideTab, choose = {
                                    guideFocus = null; guideTab = it
                                }, focus = guideFocus) { trying = it }
                                SettingsPage.Licenses -> NotebookLicenses { license = it; page = SettingsPage.License }
                                SettingsPage.License -> NotebookLicense(license)
                                SettingsPage.VoiceProfiles -> NotebookVoiceProfiles(app.voiceIdentity)
                                SettingsPage.Diagnostics -> NotebookDiagnostics(app, diagnosticRun, preferredModel, rev, !busy, wordTimings,
                                    changeTimings = { wordTimings = it; preferences.edit { putBoolean("benchmarkWordTimings", it) } },
                                    export = exports::measurements, session = {
                                        app.main.launch {
                                            val intent = app.shareSession()
                                            if (intent == null || !runCatching { startActivity(intent) }.isSuccess)
                                                app.notice(NoticeKind.Error, R.string.session_share_failed)
                                        }
                                    })
                                else -> Unit
                            }
                        }
                        Place.Transcribing -> {
                            val clip = checkNotNull(clip)
                            // Never show the previous version's text while the new run loads.
                            val current = run?.takeIf { it.id == transcription?.run }
                            TranscribingScreen(clip, state.waveform, { app.clips.measureWaveform(clip) }, current, state.lines.takeIf { current != null }.orEmpty(),
                            preparing = transcription?.fraction == null, pausing = transcription?.pausing == true, palette = reading, notice = noticeParts,
                            backEnabled = screenBack().enabled, back = back, pause = app::pauseTranscription)
                        }
                        Place.Saved -> RecordedWave(app.levels, state.clip?.takeIf { it.id == wanted.clip },
                            state.waveform.takeIf { state.clip?.id == wanted.clip }.orEmpty(), recorderWave, reading, raised = raisedClip == wanted.clip,
                            onBlue = { savedBlue = it }) { raisedClip = wanted.clip }
                        Place.Loading -> if (state.loadFailed) Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text(stringResource(R.string.library_load_failed))
                        } else SlowLoading()
                        Place.Library, Place.Reader -> Unit
                    }
                    }
                    if (screen.place == Place.Saved && state.clip?.id == wanted.clip) keptSaved[0] = state
                    val leavingSaved by remember { derivedStateOf { motion.leavingSaved } }
                    keptSaved[0]?.takeIf { leavingSaved }?.let { saved ->
                        Box(motion.departing(Modifier.fillMaxSize())) { RecordedWave(app.levels, saved.clip, saved.waveform, null, reading, raised = true) }
                    }
                    if (readerView != null && readerSheet != null) Column(Modifier.fillMaxSize()) {
                        key(readerView.clip.id, readerView.run?.id) {
                            val state = readerView.state
                            val clip = readerView.clip
                            val run = readerView.run
                            val runModel = state.models.firstOrNull { it.id == run?.model }
                            val resumable = run != null && !run.done && run.revision == runModel?.revision && run.version == CHECKPOINT_VERSION
                            val resumeModel = runModel?.takeIf { resumable && it.id in state.ready }
                            val lines = state.lines.takeIf { run != null }.orEmpty()
                            val notes = state.notes
                            val hasSpeech = remember(lines) { lines.any { it.text.isNotBlank() } }
                            val noteActions = run?.takeIf { it.done && hasSpeech }?.let { finished ->
                                val modelReady = state.readerModelReady
                                ReaderNoteActions(notes.copy(title = notes.title.takeIf { modelReady && clip.title == null }),
                                    modelReady = modelReady, modelUnsupported = state.readerModelUnsupported,
                                    work = readerProgress(READER_SUMMARY, READER_INSTALL), titleWork = readerProgress(READER_TITLE),
                                    download = { summaryClip = clip.id; setup = true; prepareModel(READER_MODEL) },
                                    downloading = working?.takeIf { it.key == READER_MODEL }?.let { (it.fractionOf(ReaderModel.PACK) * 100).toInt() }, install = { readerModelPicker.launch(arrayOf("*/*")) },
                                    summarize = if (modelReady && !notes.summaryDeclined) ({ kind -> app.readerGeneration.generate(finished, notes.edit, kind) }) else null,
                                    suggestTitle = if (modelReady && clip.title == null) ({ app.readerGeneration.generate(finished, notes.edit, summary = null) }) else null,
                                    acceptTitle = { title ->
                                        app.local("rename", getString(R.string.saving_title), getString(R.string.rename_failed)) {
                                            val current = app.journal.readerNotes(finished.id)
                                            check(current.edit == notes.edit && current.title == title && app.clips.get(clip.id)?.title == null)
                                            check(app.rename(clip.id, title))
                                        }
                                    }, editTitle = { libraryDialogs.rename(clip.id, fromSuggestion = true) }, dismissTitle = {
                                        app.main.launch {
                                            val ok = withContext(Dispatchers.IO) { runCatching { app.journal.saveSuggestedTitle(finished.id, notes.edit, null) }.getOrDefault(false) }
                                            if (ok) app.changed() else app.notice(NoticeKind.Error, R.string.title_suggestion_dismiss_failed)
                                        }
                                    })
                            }
                            val speakerActions = run?.takeIf { it.done && hasSpeech }?.let { completed ->
                                ReaderSpeakerActions(state.speakers, state.people.orEmpty(), SPEAKER_MODEL in state.ready,
                                    separate = { askForVoices(clip, completed) })
                            }
                            NotebookReader(app, clip, state.waveform, motion.closing, motion.continued, { motion.cover }, run?.id, lines, state.moments, state.organization.tags(clip.id),
                                { libraryDialogs.organizing = Organize(OrganizeKind.Tags, arrayListOf(clip.id)) },
                                versions = if (state.runs.size > 1) ({ RunMenu(run, state.runs, state.models, reading) { r -> app.selection.value = Selection(clip.id, r.id) } }) else null, readerView.line, !busy && !voicesShown && libraryDialogs.deleteIDs.isEmpty(), reading, back,
                                sheet = readerSheet, playbackBottom = playbackBottom, noteActions = noteActions, speakerActions = speakerActions,
                                tips = tips.targets,
                                onZoomed = { preferences.markTipUsed(Tip.Pinch); tips.close() },
                                notice = if (run == null) null else state.uncovered?.let { languageNotice(it, { tryModelFor(clip, it.code) }) { closeLanguageNotice(run) } },
                                // One question at a time.
                                invite = when {
                                    run == null || state.uncovered != null -> null
                                    showVoicesInvite(run, hasSpeech, state.speakers, state.people.orEmpty(), voicesInviteAnswered) ->
                                        ReaderInvite(stringResource(R.string.voices_invite_title),
                                            stringResource(R.string.voices_invite_detail, remember(state.people) { ListFormatter.getInstance().format(state.people.orEmpty()) }),
                                            stringResource(R.string.speaker_separate), stringResource(R.string.voices_invite_dismiss), { askForVoices(clip, run) }, ::answerVoicesInvite)
                                    showModelInvite(run, state.runs.size, hasSpeech, transcriptionModels.map(Model::id), inviteAnswered) ->
                                        ReaderInvite(stringResource(R.string.model_invite_title), stringResource(R.string.model_invite_detail),
                                            stringResource(R.string.transcribe_again), stringResource(R.string.model_invite_dismiss), { tryAnotherModel(clip, run) }, ::answerInvite)
                                    else -> null
                                },
                                firstTab = if (summaryClip == clip.id) ReaderTab.Summary else ReaderTab.Transcript,
                                onExport = if (run != null && lines.isNotEmpty()) ({ exports.transcript(run.id) }) else null,
                                reportError = { app.notice(NoticeKind.Error, R.string.playback_failed) }, menuItems = { dismiss ->
                                    NotebookMenuItem(stringResource(R.string.rename)) { dismiss(); libraryDialogs.rename(clip.id) }
                                    if (run != null) {
                                        NotebookMenuItem(stringResource(R.string.transcribe_again)) {
                                            dismiss(); openRetranscribe(clip, run)
                                        }
                                        if (!run.isExample) NotebookMenuItem(stringResource(R.string.transcription_details)) {
                                            dismiss(); diagnosticRun = run.id; page = SettingsPage.Diagnostics
                                        }
                                    }
                                    NotebookMenuItem(stringResource(R.string.models)) { dismiss(); setup = true }
                                    NotebookMenuItem(stringResource(R.string.delete_recording)) { dismiss(); libraryDialogs.deleteIDs = listOf(clip.id) }
                                }, controls = if (run?.done == true && (lines.isNotEmpty() || state.uncovered != null)) null else ({
                                    if (run != null && !run.done) Text(stringResource(R.string.saved_through, notebookTime(run.completedSeconds)))
                                    if (run?.done == false && !resumable) Text(stringResource(R.string.version_cannot_resume))
                                    if (run?.done == true && lines.isEmpty()) Text(stringResource(R.string.no_speech))
                                    val offer = status.offer(clip.id, fresh = run == null, modelReady = preferredReady != null)
                                    when {
                                        offer != null -> LineOfferPanel(offer, title = { id -> state.clips.firstOrNull { it.id == id }?.displayTitle(this@Workbench, locale) }, enabled = !busy,
                                            join = { preferredReady?.let { app.startRun(clip, it.id, null) } }, leave = { app.transcriptionQueue.drop(clip.id) })
                                        run == null && preferredReady != null -> {
                                            TranscriptionEstimate(state.paces[preferredReady.id], clip.duration)
                                            Button(enabled = !busy, modifier = Modifier.heightIn(min = 48.dp), colors = cobaltButton(), onClick = { app.startRun(clip, preferredReady.id, null) }) {
                                                Text(stringResource(R.string.transcribe))
                                            }
                                        }
                                        run == null -> TextButton(onClick = { chooseModelFor(clip) }, enabled = !busy) {
                                            Text(stringResource(if (arriving == null) R.string.choose_model else R.string.summary_model_arriving))
                                        }
                                        resumeModel != null -> {
                                            TranscriptionEstimate(state.paces[resumeModel.id], run.duration - run.completedSeconds)
                                            Button(enabled = !busy, modifier = Modifier.heightIn(min = 48.dp), colors = cobaltButton(), onClick = { if (app.startRun(clip, resumeModel.id, run)) noticeQueued(clip) }) {
                                                Text(if (waits(clip.id)) stringResource(R.string.queue_add) else stringResource(R.string.resume_from, notebookTime(run.completedSeconds)))
                                            }
                                        }
                                        resumable -> {
                                            Text(stringResource(R.string.model_reinstall_to_resume, runModel.displayName))
                                            TextButton(onClick = { setup = true }, enabled = !busy) { Text(stringResource(R.string.prepare_model)) }
                                        }
                                        !run.done || lines.isEmpty() -> TextButton(onClick = { openRetranscribe(clip, run) }, enabled = !busy) {
                                            Text(stringResource(R.string.transcribe_again))
                                        }
                                    }
                                }))
                        }
                    }
                    }
                }
            }
        }
        Spacer(Modifier.fillMaxSize().drawBehind { with(motion) { drawSpread(reading.field) } })
        // The library is ready underneath, so the blue can close onto its Record button.
        AnimatedVisibility(introShown, enter = fadeIn(tween(180)), exit = if (intro.step == Step.Leave) ExitTransition.None else fadeOut(tween(180))) {
            LaunchedEffect(Unit) {
                if (intro.step != Step.Launch) return@LaunchedEffect
                withTimeoutOrNull(900) { snapshotFlow { launched }.first { it } } // Android may open the app without a launch screen.
                intro.go(Step.Welcome)
            }
            val readyName = introModelId?.let { key -> transcriptionModels.firstOrNull { it.id == key }?.displayName ?: ModelGuide.forId(key)?.displayName }
            val introModel = preparingModel?.takeIf { introPreparation != null } ?: recommendedModel
            Onboarding(intro, reading, revisit = false, introModel, introPreparation, downloadable = recommendedModel != null && !busy && state.freeModelSpace != null,
                record = { recordButton }, download = { ((introPreparation as? Preparation.Failed)?.key ?: recommendedModel?.id)?.let { prepareModel(it) } },
                cancel = app.preparation::cancel, dismiss = app.preparation::clear, others = { onboardingModels = true; setup = true },
                leave = ::leaveIntroduction, active = introShown, readyModelName = readyName, smallestModelBytes = smallestModelBytes, mobileData = app.preparation::useMobileData)
        }
        // Over the transcript, which is still there underneath.
        AnimatedVisibility(voicesShown, enter = fadeIn(tween(180)), exit = fadeOut(tween(180))) {
            // Seed from the current flow value on entry, before the screen's collector catches up.
            val scenePreparation by app.preparation.state.collectAsState()
            val current = (preparation ?: scenePreparation)?.takeIf { it.key == SPEAKER_MODEL && it !is Preparation.Ready }
            // Keeps its last state while it fades.
            var last by remember { mutableStateOf(current) }
            SideEffect { if (current != null) last = current }
            val attempt = current ?: last
            val model = state.models.firstOrNull(Model::speakers)
            val leave = { if (preparation is Preparation.Failed) app.preparation.clear(); voices.close() }
            BackHandler(voicesShown, leave)
            Box(Modifier.fillMaxSize().background(reading.field).pointerInput(Unit) { }) {
                if (attempt != null && model != null) ModelPreparationScreen(model, attempt, reading,
                    cancel = { if (working == null) voices.close() else app.preparation.cancel() },
                    retry = { prepareModel(SPEAKER_MODEL) }, later = leave, mobileData = app.preparation::useMobileData,
                    active = voicesShown, voicesOf = clip?.let { recordingTitle(it) }.orEmpty())
            }
        }
        if (clip != null && voices.asking == clip.id && screen.place == Place.Reader)
            VoicesSheet(state.models.firstOrNull(Model::speakers)?.bytes ?: 0L, waitingForAnother = working != null, voices::close) { downloadVoices(clip) }
        AnimatedVisibility(page == SettingsPage.Welcome, enter = fadeIn(tween(180)), exit = fadeOut(tween(180))) {
            val again = rememberSaveable(saver = Introduction.Saver) { Introduction() }
            LaunchedEffect(Unit) { again.run() }
            LaunchedEffect(Unit) { if (again.step == Step.Launch) { delay(200); again.go(Step.Welcome) } }
            Onboarding(again, reading, revisit = true, model = null, preparation = null, downloadable = false, record = { null },
                download = { }, cancel = { }, dismiss = { }, others = { }, leave = { if (page == SettingsPage.Welcome) page = SettingsPage.Home })
        }
        var tried by remember { mutableStateOf(trying) }
        if (trying != null) tried = trying
        AnimatedVisibility(trying != null, enter = fadeIn(tween(180)), exit = fadeOut(tween(180))) {
            tried?.let { GuideDemo(app, reading, it, lineTap, active = trying != null) { trying = null } }
        }
        // It stays while it fades out, without taking touches.
        var lighting by remember { mutableStateOf<Tip?>(null) }
        if (lit != null) lighting = lit
        lighting?.let { tip ->
            val visit = tips.visit
            val several = visit.tips.size > 1
            Spotlight(tip, tips.targets, if (visit.last) R.string.tip_got_it else R.string.intro_next, tips::next, tips::close, shown = lit != null,
                closeLabel = if (visit.last) null else R.string.intro_skip,
                steps = if (several) stringResource(R.string.guide_step, visit.step + 1, visit.tips.size) else null,
                onLit = { if (!several) tips.close() }) { lighting = null }
        }
        if (clip != null && review != null && showSaveReview(review, busy, modelsOpen, page, raisedClip == clip.id)) {
            val close = { app.selection.value = Selection(); searching = false; query.clearText() }
            val continuing = run?.takeIf { resumable && it.model == preferredReady?.id }
            SaveReviewSheet(app, clip, state.organization, state.people, review, close, ready = preferredReady != null, waits = waits(clip.id), arriving = arriving != null,
                pace = state.paces[preferredReady?.id], remaining = clip.duration - (continuing?.completedSeconds ?: 0.0), transcribe = {
                if (preferredReady == null) chooseModelFor(clip)
                else {
                    searching = false; query.clearText()
                    app.selection.value = selected.copy(review = null)
                    // It may have started by itself while the sheet was open.
                    if (app.transcription.value?.clip != clip.id) app.startRun(clip, preferredReady.id, continuing)
                }
            })
        }
        // Keep the windows in their original order; these requests are independent.
        captureRequests.ConfirmDiscard(app, op, busy) { app.command(CaptureService::class.java, it, DISCARD) }
        modelDialogs.RemovePack(app, state.models, setup, busy, working?.key, modelsInUse(transcription, queue)) { removed ->
            if (preferredModel == removed) {
                preferredModel = ""
                preferences.edit { remove("model") }
            }
        }
        if (showExample) ExampleOfferSheet(italianAudio = app.exampleLanguage == "it", presentation = examplePresentation,
            failed = exampleAnswer == ExampleAnswer.Failed, decline = { app.answerExample(accept = false) },
            accept = { app.answerExample(accept = true) },
            closed = { app.finishExampleAnswer(exampleAnswer, loadFailed = exampleLoad == ExampleReaderLoad.Failed) }, notice = { modifier ->
                val sheetFocused = LocalWindowInfo.current.isWindowFocused
                SideEffect { exampleFocused = sheetFocused }
                noticeHost(modifier)
            })
        if (showWhatsNew(whatsNew, libraryFree && !showExample, trying != null)) notesFor(BuildConfig.VERSION_CODE)?.let { notes ->
            val seen = { whatsNew = false; markNotesSeen() }
            WhatsNewSheet(notes, tryOut = { trying = it }, earlier = {
                seen(); guideFocus = null; guideTab = GuideTab.News; page = SettingsPage.Guide
            }, close = seen)
        }
        if (queueOpen && state.loaded) QueueSheet(status, state.clips, close = { queueOpen = false }, pause = app::pauseTranscription, resume = app.transcriptionQueue::resume,
            remove = { app.transcriptionQueue.drop(it) })
        libraryDialogs.OrganizeLibrary(app, state.clips, state.organization, shown)
        recording.Permissions()
        modelDialogs.RemoveReaderModel(app, setup, busy)
        libraryDialogs.EditRecordings(app, state.clips, state.notes.title, busy)
        exports.Transcript(app, clip, run, busy)
        exports.Measurements()
        if (clip != null && showRetranscribe(screen.place, repeatOpen)) {
            val candidate = transcriptionModels.firstOrNull { it.id == repeat.model }
            RetranscribeSheet(clip, transcriptionModels, candidate, state.ready, state.paces[candidate?.id], !busy,
                language = repeat.language, chooseLanguage = repeat::chooseLanguage, close = repeat::close,
                select = { repeat.chooseModel(it.id) },
                transcribe = { model ->
                    val language = repeat.language
                    repeat.close()
                    rememberModel(model.id)
                    if (app.startRun(clip, model.id, null, language)) noticeQueued(clip)
                }, download = { prepareModel(it.id) }, install = { pickPack(it.id) }, waits = waits(clip.id))
        }
    }
}

/** Names the version on screen. */
@Composable private fun RunMenu(current: Run?, runs: List<Run>, models: List<Model>, palette: ReadingPalette, select: (Run) -> Unit) {
    val place = runs.indexOfFirst { it.id == current?.id }
    SmallDropdown(if (place < 0) stringResource(R.string.versions) else stringResource(R.string.version_number, runs.size - place),
        stringResource(R.string.choose_version), palette.accent) { close ->
        runs.forEachIndexed { index, run ->
            val name = if (run.isExample) stringResource(R.string.example_run)
                else models.firstOrNull { it.id == run.model }?.displayName ?: run.model
            val status = if (run.done) stringResource(R.string.version_complete) else stringResource(R.string.saved_through, notebookTime(run.completedSeconds))
            NotebookMenuItem(stringResource(R.string.version_item, runs.size - index, name, status),
                onClick = { close(); select(run) },
                trailingIcon = if (run.id == current?.id) ({ NotebookIcon(Glyph.Check) }) else null)
        }
    }
}

/** One wide button, two equal ones in a row, or stacked with the main (second) one on top when a label would not fit its half. */
@Composable
internal fun SideBySide(content: @Composable () -> Unit) = Layout(content, Modifier.fillMaxWidth()) { buttons, constraints ->
    val gap = 8.dp.roundToPx()
    val width = constraints.maxWidth
    val half = if (buttons.size == 1) width else (width - gap) / 2
    val row = buttons.all { it.maxIntrinsicWidth(Constraints.Infinity) <= half }
    val each = if (row) half else width
    val placed = buttons.map { it.measure(Constraints(minWidth = each, maxWidth = each)) }
    if (row) layout(width, placed.maxOf { it.height }) { placed.forEachIndexed { i, it -> it.placeRelative(i * (half + gap), 0) } }
    else layout(width, placed.sumOf { it.height } + gap * (placed.size - 1)) {
        var y = 0
        placed.asReversed().forEach { it.placeRelative(0, y); y += it.height + gap }
    }
}
