package org.amicoscript.phase0

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.core.content.edit
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.animation.ExitTransition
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
        app.updates.foreground()
    }
    override fun onStop() {
        super.onStop()
        app.updates.stopListening()
        if (!isChangingConfigurations) {
            app.visible = false
            app.session.note(SessionEvent.Hidden)
            if (app.operation.value?.kind == "reader-generate") app.readerGeneration.cancel()
            app.onHidden?.invoke()
        }
    }

    private fun receive(incoming: Intent?) {
        if (incoming?.action != Intent.ACTION_SEND) return
        setIntent(Intent(this, MainActivity::class.java))
        val uri = runCatching {
            if (Build.VERSION.SDK_INT >= 33) incoming.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") incoming.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        }.getOrNull() ?: incoming.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
        if (uri == null) app.notices.value = getString(R.string.shared_audio_missing)
        else importAudio(app, uri, Review.Shared)
    }
}

private fun importAudio(app: PhaseApp, uri: Uri, review: Review) {
    if (app.operation.value != null) {
        app.notices.value = app.getString(R.string.import_busy)
        return
    }
    app.local("import", app.getString(R.string.import_loading), app.getString(R.string.import_failed)) {
        app.select(app.clips.importUri(app.contentResolver, uri, app.getString(R.string.imported_audio_name)), review)
    }
}

private fun PhaseApp.command(type: Class<out Service>, id: String, action: String) {
    startService(Intent(this, type).setAction(action).putExtra(EXTRA_TOKEN, id))
}
private fun PhaseApp.startRun(clip: Clip, model: Model, run: Run?) {
    serviceStart(TranscribeService::class.java, "asr", getString(R.string.loading_model)) {
        putExtra("clip", clip.id); putExtra("model", model.id); run?.let { putExtra("run", it.id) }
    }
}

private data class Snapshot(val selection: Selection = Selection(), val models: List<Model> = emptyList(), val ready: Set<String> = emptySet(),
                            val packs: Map<String, PackStorage> = emptyMap(), val freeModelSpace: Long? = null,
                            val paces: Map<String, TranscriptionPace> = emptyMap(),
                            val clips: List<Clip> = emptyList(), val drafts: List<PendingDraft> = emptyList(),
                            val organization: LibraryOrganization = LibraryOrganization(),
                            val clip: Clip? = null, val runs: List<Run> = emptyList(), val run: Run? = null, val lines: List<Line> = emptyList(),
                            val readerModelReady: Boolean = false, val readerModelInstalled: Boolean = false, val readerModelUnsupported: Int? = null,
                            val notes: ReaderNotes = ReaderNotes(), val people: List<String>? = null,
                            val speakers: SpeakerLabels? = null, val moments: List<Moment> = emptyList(), val waveform: List<Float> = emptyList(),
                            val loaded: Boolean = false, val loadFailed: Boolean = false)

/** Reads the animation on its own, so changing the icons never recomposes the screen halfway through it. */
@Composable
private fun MainActivity.StatusBarIcons(dark: Boolean, blueBelow: () -> Boolean, onBlue: () -> Boolean) {
    val view = androidx.compose.ui.platform.LocalView.current
    val blue by rememberUpdatedState(onBlue)
    val darkTop by remember { derivedStateOf { blue() } }
    val below by rememberUpdatedState(blueBelow)
    val darkBottom by remember { derivedStateOf { below() } }
    // Read both while composing, even in dark: the launch screen leaves the light theme's icons behind, and only its end runs the effect again.
    val lightBottom = !darkBottom && !dark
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
    val systemDark = isSystemInDarkTheme()
    val dark = when (appearance) { Appearance.System -> systemDark; Appearance.Light -> false; Appearance.Dark -> true }
    val theme = if (dark) notebookDark else notebookLight
    val reading = remember(dark) { ReadingPalette(dark) }
    var welcomed by remember { mutableStateOf(preferences.getBoolean("welcomed", false)) }
    var notesSeen by remember { mutableStateOf(preferences.getInt("notesSeen", 0).takeIf { it > 0 }) }
    var whatsNew by rememberSaveable { mutableStateOf(false) }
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
    var query by rememberSaveable { mutableStateOf("") }
    val rev by app.revision.collectAsStateWithLifecycle()
    val wanted by app.selection.collectAsStateWithLifecycle()
    val op by app.operation.collectAsStateWithLifecycle()
    val pausedDraft by app.pausedCapture.collectAsStateWithLifecycle()
    val message by app.notices.collectAsStateWithLifecycle()
    var preferredModel by rememberSaveable { mutableStateOf(preferences.getString("model", null).orEmpty()) }
    val preparation by app.preparation.state.collectAsStateWithLifecycle()
    var packID by rememberSaveable { mutableStateOf("") }
    var setup by rememberSaveable { mutableStateOf(false) }
    var discardCaptureToken by rememberSaveable { mutableStateOf<String?>(null) }
    var discardDraftID by rememberSaveable { mutableStateOf<String?>(null) }
    var removeModelID by rememberSaveable { mutableStateOf<String?>(null) }
    var captureID by rememberSaveable { mutableStateOf<String?>(null) }
    var askControls by rememberSaveable { mutableStateOf(false) }
    var micBlocked by rememberSaveable { mutableStateOf(false) }
    var exportID by rememberSaveable { mutableStateOf("") }
    var exportText by rememberSaveable { mutableStateOf(false) }
    var exportDialog by rememberSaveable { mutableStateOf(false) }
    var transcriptOptions by rememberSaveable { mutableStateOf(false) }
    var retranscribeClip by rememberSaveable { mutableStateOf<String?>(null) }
    var retranscribeModel by rememberSaveable { mutableStateOf<String?>(null) }
    val repeatOpen = retranscribeClip != null && retranscribeClip == wanted.clip && wanted.review == null
    val modelsOpen = setup || (repeatOpen && preparation != null)
    var transcriptRunID by rememberSaveable { mutableStateOf("") }
    var formatName by rememberSaveable { mutableStateOf(TranscriptFormat.TXT.name) }
    var includeTimes by rememberSaveable { mutableStateOf(true) }
    var deleteIDs by rememberSaveable { mutableStateOf(listOf<String>()) }
    var renameID by rememberSaveable { mutableStateOf<String?>(null) }
    var editingSuggestion by rememberSaveable { mutableStateOf(false) }
    var removeReaderModel by rememberSaveable { mutableStateOf(false) }
    var picked by rememberSaveable { mutableStateOf<List<String>?>(null) } // Null outside selection.
    var filter by rememberSaveable { mutableStateOf(LibraryFilter()) }
    var foldersView by rememberSaveable { mutableStateOf(preferences.getBoolean("libraryFolders", false)) }
    var filtering by rememberSaveable { mutableStateOf(false) }
    var organizing by rememberSaveable { mutableStateOf<Organize?>(null) }
    val format = TranscriptFormat.valueOf(formatName)
    var notificationRefresh by remember { mutableIntStateOf(0) }
    val asrControls = remember(rev, notificationRefresh) { app.controls(ASR_CHANNEL) }
    val micControls = remember(rev, notificationRefresh) { app.controls(MIC_CHANNEL) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val watcher = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationRefresh++
                // Back from system settings with controls enabled: let the user press Record again.
                if (app.controls(MIC_CHANNEL)) askControls = false
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) micBlocked = false
            }
        }
        lifecycle.addObserver(watcher)
        onDispose { lifecycle.removeObserver(watcher) }
    }
    fun captureNow(draft: String?) {
        if (app.operation.value != null) return
        app.notifications.cancel(MIC_NOTIFICATION)
        app.serviceStart(CaptureService::class.java, "mic", getString(R.string.opening_mic)) {
            // A new recording made inside a folder belongs there.
            if (draft != null) putExtra("draft", draft) else filter.place?.folder?.let { putExtra("folder", it) }
        }
    }
    // Without notification controls the service pauses as soon as the screen locks, so say it before recording.
    fun captureOrAsk(draft: String?) { if (app.controls(MIC_CHANNEL)) captureNow(draft) else askControls = true }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notificationRefresh++
        if (askControls && app.controls(MIC_CHANNEL)) { askControls = false; captureNow(captureID) }
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) captureOrAsk(captureID)
        // Android no longer asks, so only its settings can turn the microphone back on.
        else if (!shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) micBlocked = true
        else app.notices.value = getString(R.string.microphone_permission_denied)
    }
    fun capture(draft: String?) {
        captureID = draft
        if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) captureOrAsk(draft)
        else micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { uri -> importAudio(app, uri, Review.Imported) } }
    fun prepareModel(key: String, uri: Uri? = null) {
        if (introduced && !welcomed && (!setup || onboardingModels)) introModelId = key
        app.preparation.start(key, uri)
    }
    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && packID.isNotBlank()) prepareModel(packID, uri)
    }
    val readerModelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(app.readerGeneration::install)
    }
    fun pickPack(key: String) {
        packID = key
        modelPicker.launch(arrayOf("application/zip", "application/octet-stream"))
    }
    fun notifications() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            (!preferences.getBoolean("askedNotifications", false) || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) {
            preferences.edit { putBoolean("askedNotifications", true) }
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName))
    }
    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) app.export(exportID, uri, exportText)
    }
    val transcriptPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) result.data?.data?.let { uri ->
            app.exportTranscript(transcriptRunID, uri, format, includeTimes)
        }
    }
    val state by produceState(Snapshot(), rev, wanted, setup) {
        value = withContext(Dispatchers.IO) {
            try {
                val clips = app.clips.list().sortedWith(compareByDescending<Clip> { it.createdAt != null }.thenByDescending { it.createdAt })
                val clip = clips.firstOrNull { it.id == wanted.clip }
                val runs = clip?.let { app.journal.runsFor(it.id) }.orEmpty()
                val run = if (wanted.run != null) runs.firstOrNull { it.id == wanted.run } else runs.firstOrNull()
                val models = app.models
                // Always loaded, so Models opens complete; opening it only refreshes these.
                val packs = models.items.associate { it.id to models.storage(it) }
                val paces = if ((clip == null && !setup) || op?.kind == "asr") emptyMap() else models.items.filterNot(Model::speakers)
                    .mapNotNull { model -> app.journal.transcriptionPace(model)?.let { model.id to it } }.toMap()
                Snapshot(wanted, models = models.items, ready = packs.filterValues(PackStorage::ready).keys,
                    packs = packs, freeModelSpace = models.freeBytes(), paces = paces,
                    clips = clips, drafts = app.drafts.pending(), organization = app.journal.organization.snapshot(), clip = clip, runs = runs, run = run,
                    lines = run?.let { app.journal.lines(it.id) }.orEmpty(),
                    people = clip?.let { app.journal.people(it.id) }, speakers = run?.let { app.journal.speakers(it.id) },
                    moments = clip?.let { app.journal.moments(it.id) }.orEmpty(), waveform = clip?.let(app.clips::waveform).orEmpty(),
                    readerModelReady = app.readerModel.ready, readerModelInstalled = app.readerModel.installed, readerModelUnsupported = app.readerModel.unsupportedReason,
                    notes = run?.takeIf(Run::done)?.let { app.journal.readerNotes(it.id) } ?: ReaderNotes(), loaded = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Snapshot(loadFailed = true)
            }
        }
    }
    val selected = if (state.loaded) settled(wanted, state.selection, state.clip?.id, state.run?.id) else wanted
    val busy = op != null
    val readerWork = op?.kind == "reader-generate" || op?.kind == "reader-install"
    // No service owns model setup, so a sleeping screen could stall a long download.
    val view = LocalView.current
    val settingUpModel = op?.kind == "reader-install" || op?.kind == "model"
    val clip = state.clip?.takeIf { it.id == selected.clip }
    val review = selected.review
    // A filter or selection must not hide the recording that was just added.
    var added by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(wanted) { if (wanted.review != null) { filter = filter.copy(tags = emptyList()); picked = null; added = wanted.clip } }
    // Among folders, wait in the one that holds it, also when the save sheet moves it.
    LaunchedEffect(state, wanted) {
        if (!state.loaded) return@LaunchedEffect
        filter = state.organization.kept(filter)
        if (foldersView && wanted.review != null && state.clips.any { it.id == wanted.clip }) filter = LibraryFilter(LibraryPlace(state.organization.folderOf[wanted.clip]))
    }
    val activeASR = op?.kind == "asr"
    val activeMic = op?.kind == "mic"
    val recorder = activeMic || (pausedDraft != null && selected.clip == null && !modelsOpen && page == null)
    val reader = clip != null && review == null && !modelsOpen && page == null && !activeASR && !recorder
    val welcome = !welcomed && state.loaded && state.clips.isEmpty() && state.drafts.isEmpty() && state.ready.isEmpty() &&
        !modelsOpen && page == null && !recorder && !busy && message == null
    // Its own download makes the app busy, so the introduction stays until it is left. Audio shared meanwhile goes first.
    val introducing = (leavingIntroduction || !welcomed && (welcome || introduced)) && wanted.clip == null && (op == null || op?.kind == "model")
    val introShown = introducing && !modelsOpen
    // Android may open the app without a launch screen.
    val started by produceState(launched) { withTimeoutOrNull(900) { snapshotFlow { launched }.first { it } }; value = true }
    SideEffect { introduced = introducing && !welcomed; this@Workbench.introducing = introShown }
    val library = state.loaded && (selected.clip == null || review != null)
    val shown = remember(state.organization, filter) { if (state.loaded) state.organization.kept(filter) else filter }
    val visible = remember(state.clips, state.organization, shown) { state.clips.filter { state.organization.includes(shown, it.id) } }
    val entries = rememberLibraryEntries(app, state.clips, rev, library)
    // Each folder opens from its top, while the library and its folders keep their place.
    val allList = rememberLazyListState()
    val foldersList = rememberLazyListState()
    val libraryList = key(shown.place) { rememberLazyListState() }.takeIf { shown.place != null } ?: allList
    val marked = shownPicks(picked, visible.map(Clip::id))
    val showRecord = library && !recorder && !modelsOpen && page == null && !searching && !busy && wanted.review == null && marked == null
    val run = state.run?.takeIf { it.clip == clip?.id && (selected.run == null || it.id == selected.run) }
    val screen = when {
        recorder -> Screen(Place.Recorder, depth = 1)
        modelsOpen && (state.loaded || state.loadFailed) -> Screen(Place.Models, if (preparation != null) "preparation" else null, if (preparation != null) 3 else 2)
        page != null -> Screen(Place.Settings, page?.name, when (page) { SettingsPage.Home -> 1; SettingsPage.License -> 4; SettingsPage.Licenses -> 3; else -> 2 })
        activeASR && clip != null -> Screen(Place.Transcribing, depth = 1)
        // Also while the saved recording loads, so the library never flashes in between.
        wanted.review == Review.Recorded && !state.loadFailed -> Screen(Place.Saved, depth = 1)
        reader -> Screen(Place.Reader, depth = 1)
        library -> if (searching && review == null) Screen(Place.Library, "search", 2) else Screen(Place.Library, shown.place?.let { "folder-${it.folder}" }, if (shown.place != null) 1 else 0)
        else -> Screen(Place.Loading)
    }
    val showUpdate = screen.place == Place.Library && started && !splashShown && !introducing &&
        !searching && review == null && shown.place == null
    val update = if (showUpdate) app.updates.card(busy || pausedDraft != null) else null
    val canOpenUpdate by rememberUpdatedState(showUpdate && marked == null)
    val motion = rememberScreenMotion(screen) { recordFrom.also { if (screen.place == Place.Recorder) recordFrom = null } }
    val uncovered by remember { derivedStateOf { motion.cover <= 0f } }
    val kept = remember { arrayOfNulls<ReaderView>(1) }
    val keptSaved = remember { arrayOfNulls<Snapshot>(1) }
    if (screen.place == Place.Reader && clip != null) kept[0] = ReaderView(state, clip, run, selected.line)
    val readerView = kept[0].takeIf { screen.place == Place.Reader || (motion.closing && !uncovered) }
    val readerSheet = readerView?.let { view -> key(view.clip.id, view.run?.id) {
        val position = rememberSaveable { mutableStateOf(ReaderPosition.Open) }
        remember { ReaderSheet(position) }
    } }
    val wide = phoneLandscape()
    val fullReader by remember(wide, screen.place, readerSheet) { derivedStateOf {
        !wide && screen.place == Place.Reader && readerSheet?.displayed == true && readerSheet.full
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
    val preparingModel = state.models.firstOrNull { it.id == preparation?.key }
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
    fun openRetranscribe(clip: Clip, run: Run) {
        retranscribeClip = clip.id
        retranscribeModel = preferredReady?.id ?: run.model
    }
    fun closeRetranscribe() { retranscribeClip = null; retranscribeModel = null }
    LaunchedEffect(selected.clip, review) {
        if (retranscribeClip != null && !repeatOpen) {
            if (!setup) app.preparation.clear()
            closeRetranscribe()
        }
    }
    LaunchedEffect(preparation) {
        (preparation as? Preparation.Ready)?.let {
            val introModel = introduced && !welcomed && it.key == introModelId
            if (introModel) completeIntroModel(it.key)
            else if (it.key != SPEAKER_MODEL) {
                if (repeatOpen && !setup) retranscribeModel = it.key else selectPrepared(it.key)
            }
            app.preparation.clear()
            // The drawer already marks its downloaded model ready when it reopens.
            if (!repeatOpen && !introModel) state.models.firstOrNull { model -> model.id == it.key }?.let { model ->
                app.notices.value = getString(R.string.model_now_ready, if (model.speakers) getString(R.string.speaker_model) else model.displayName)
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
    fun leaveModels() { setup = false; onboardingModels = false; app.preparation.clear() }
    val back: () -> Unit = {
        when {
            readerWork -> app.readerGeneration.cancel()
            preparation is Preparation.Working -> app.preparation.cancel()
            preparation is Preparation.Failed -> { app.preparation.clear(); if (onboardingModels) leaveModels() }
            setup -> leaveModels()
            page == SettingsPage.License -> page = SettingsPage.Licenses
            page == SettingsPage.Licenses -> page = SettingsPage.About
            page == SettingsPage.Diagnostics && diagnosticRun != null -> { page = null; diagnosticRun = null }
            page == SettingsPage.Home -> page = null
            page != null -> page = SettingsPage.Home
            else -> app.selection.value = Selection()
        }
    }
    fun clearPaused(draft: String) {
        app.pausedCapture.value?.takeIf { it.id == draft }?.let { app.pausedCapture.compareAndSet(it, null) }
    }
    fun leavePaused() { app.pausedCapture.value = null }
    fun saveDraft(draft: String) {
        app.local("save", getString(R.string.saving_draft), getString(R.string.save_draft_failed)) {
            app.levels.forget() // Paused bars have already settled; there is nothing to zoom out from.
            val saved = app.drafts.save(draft)
            clearPaused(draft)
            app.notifications.cancel(MIC_NOTIFICATION)
            app.select(saved, Review.Recorded)
        }
    }
    fun discardDraft(draft: String) {
        app.local("discard", getString(R.string.discarding_draft), getString(R.string.discard_draft_failed)) {
            try { app.discardDraft(draft) }
            finally {
                // A failed unlink may still have durably hidden the draft.
                if (app.drafts.getPending(draft) == null) {
                    clearPaused(draft)
                    app.notifications.cancel(MIC_NOTIFICATION)
                }
            }
        }
    }
    fun discardMic(frames: Long) {
        val mic = op?.takeIf { it.kind == "mic" && !it.pausing }
        if (mic != null && captureID == null && frames < 5 * SAMPLE_RATE) app.command(CaptureService::class.java, mic.id, DISCARD)
        else if (mic != null) discardCaptureToken = mic.id
        else if (!busy) discardDraftID = pausedDraft?.id
    }
    /** Leaving never costs a recording: only Discard does. Before the microphone opens there is nothing to keep. */
    fun leaveMic() {
        val mic = op?.takeIf { it.kind == "mic" && !it.pausing } ?: return
        app.command(CaptureService::class.java, mic.id, if (app.micLive.value || captureID != null) PAUSE else DISCARD)
    }
    val gestures = rememberCoroutineScope()
    PredictiveBackHandler((clip != null || modelsOpen || page != null) && !activeASR && !recorder) { gesture ->
        // Only where Back leads to the library already waiting under the reader.
        val preview = screen.place == Place.Reader && !searching && !busy && preparation == null && !motionOff()
        try {
            gesture.collect { if (preview) motion.previewBack(it.progress) }
            if (!busy || readerWork || preparation is Preparation.Working) back()
        } catch (canceled: CancellationException) {
            if (preview) gestures.launch { motion.cancelBack() }
            throw canceled
        }
    }
    BackHandler(shown.place != null && screen.place == Place.Library && !searching && marked == null && review == null) { filter = LibraryFilter() }
    var savedBlue by remember { mutableStateOf(false) }
    var raisedClip by rememberSaveable { mutableStateOf<String?>(null) }
    var recorderWave by remember { mutableStateOf<Rect?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val noticeParts: NoticeParts = remember { mutableStateMapOf() }
    val canShowNotice = LocalWindowInfo.current.isWindowFocused && page != SettingsPage.Welcome && !introShown
    LaunchedEffect(message, canShowNotice) {
        // Match the notice stream: a newer message replaces the current one. Wait while a dialog has focus.
        val current = message ?: return@LaunchedEffect
        if (!canShowNotice) return@LaunchedEffect
        snackbar.showSnackbar(current, withDismissAction = true, duration = SnackbarDuration.Long)
        app.notices.compareAndSet(current, null)
    }
    val asking = filtering || organizing != null || renameID != null || deleteIDs.isNotEmpty() || askControls || micBlocked ||
        discardDraftID != null || discardCaptureToken != null
    val libraryFree = showRecord && uncovered && !introducing && !asking
    // Menus and permission requests take the focus too.
    val canShowNews = libraryFree && started && !splashShown && LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(canShowNews) {
        if (!canShowNews) return@LaunchedEffect
        if (unseenNotes(BuildConfig.VERSION_CODE, notesSeen, welcomed) != null) whatsNew = true
        // Shared audio can come before the introduction, which then never shows: the next update must still find a version.
        else if (notesSeen == null) markNotesSeen()
    }
    DisposableEffect(view, activeASR || settingUpModel) {
        view.keepScreenOn = activeASR || settingUpModel
        onDispose { view.keepScreenOn = false }
    }
    SideEffect { if (state.loaded || state.loadFailed) ready = true }
    StatusBarIcons(dark, blueBelow = { splashShown || modelScene || motion.blueAtBottom || page == SettingsPage.Welcome || (introShown && intro.timeline[Part.Close] < .1f) }) { splashOnTop || modelScene || page == SettingsPage.Welcome || (introShown && intro.timeline[Part.Close] < .85f) || motion.blueAtTop || (motion.cover > .1f && !fullReader) || motion.listening > .5f || (screen.place == Place.Saved && savedBlue) }

    MaterialTheme(theme, typography = notebookType) {
        val insets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
        val playbackBottom = maxOf(8.dp, 32.dp - insets.asPaddingValues().calculateBottomPadding())
        Scaffold(modifier = Modifier.imePadding().then(if (introShown || page == SettingsPage.Welcome) Modifier.clearAndSetSemantics { } else Modifier), contentWindowInsets = insets, containerColor = if (modelScene) reading.field else theme.surface, contentColor = theme.onSurface,
            snackbarHost = {
                val controls = if (fullReader) maxOf(playbackBottom + readerPlaybackSize,
                    with(LocalDensity.current) { (readerSheet?.controlsHeight ?: 0).toDp() }) + 6.dp else 0.dp
                SnackbarHost(snackbar, Modifier.noticePlace(noticeParts, insets).widthIn(max = 680.dp).fillMaxWidth().padding(bottom = controls)) { data ->
                    Snackbar(data, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), shape = cardShape,
                        containerColor = theme.onSurface, contentColor = theme.surface, dismissActionContentColor = theme.surface)
                }
            },
            floatingActionButtonPosition = FabPosition.Center,
            floatingActionButton = {
                Box(Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(end = 16.dp), contentAlignment = Alignment.CenterEnd) {
                    AnimatedVisibility(showRecord, enter = fadeIn(tween(180)) + scaleIn(tween(220), .8f), exit = fadeOut(tween(100)) + scaleOut(tween(100), .9f)) {
                        DisposableEffect(Unit) { onDispose { recordButton = null } }
                        // Its own entrance scales it around the centre, so take the size from the layout.
                        val touch = remember { MutableInteractionSource() }
                        ExtendedFloatingActionButton(interactionSource = touch, onClick = { if (showRecord) { recordFrom = recordButton; capture(null) } }, modifier = Modifier.onGloballyPositioned {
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
                if (title != null) TopAppBar(title = { Text(title) }, colors = if (modelScene)
                    TopAppBarDefaults.topAppBarColors(containerColor = reading.field, titleContentColor = Color.White, navigationIconContentColor = Color.White)
                    else TopAppBarDefaults.topAppBarColors(), navigationIcon = {
                    NotebookIconButton(Glyph.Back, R.string.back, !busy || readerWork || preparation is Preparation.Working, back)
                }) else Spacer(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).drawBehind {
                    if (fullReader) drawRect(reading.canvas) else {
                        drawRect(reading.field, alpha = motion.listening)
                        drawRect(reading.field, size = size.copy(height = size.height * (motion.cover / .12f).coerceIn(0f, 1f))) // The player follows it down.
                    }
                })
            }
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = if (wide) Dp.Unspecified else 680.dp).fillMaxSize()) {
                    if (op != null && !activeASR && !activeMic && op?.kind != "model" && op?.kind != "app-update") {
                        Surface(color = theme.surface, contentColor = theme.onSurface) {
                            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                                Text(op?.message.orEmpty())
                                op?.fraction?.let { fraction -> LinearProgressIndicator(progress = { fraction.coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(top = 8.dp)) }
                                if (readerWork) {
                                    if (op?.fraction == null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                                    TextButton(onClick = app.readerGeneration::cancel, enabled = op?.pausing != true,
                                        modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cancel)) }
                                }
                            }
                        }
                    }
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    // The library waits under the reader, so going back has nothing to build. A search stays out: its back button would answer first.
                    if (screen.place == Place.Library || motion.spreadingOverLibrary || (screen.place == Place.Reader && !searching)) Column(motion.entrance(Modifier.widthIn(max = 680.dp).fillMaxSize())
                        .graphicsLayer { alpha = if (motion.cover >= 1f) 0f else 1f }
                        .then(if (screen.place != Place.Library) Modifier.clearAndSetSemantics { } else Modifier)) {
                        NotebookLibrary(app, state.clips, visible, entries, libraryList, foldersList, state.drafts, added, { added = null }, busy || review != null, asrControls && micControls,
                            searching && review == null, query, onSearch = { searching = it; if (!it) query = "" }, onQuery = { query = it },
                            onOpen = { app.selection.value = it },
                            onImport = { importPicker.launch(arrayOf("audio/*", "application/ogg")) }, onModels = { setup = true },
                            onSettings = { page = SettingsPage.Home }, onNotifications = ::notifications,
                            resumeDraft = { recordFrom = null; capture(it) }, saveDraft = ::saveDraft, discardDraft = { discardDraftID = it },
                            organization = state.organization, filter = shown, onFilter = { filtering = true }, onTag = {
                                filter = shown.toggle(it)
                                if (foldersView && filter == LibraryFilter()) picked = null // Back among the folders, with nothing to select.
                            },
                            folders = foldersView, onFolders = { foldersView = it; preferences.edit { putBoolean("libraryFolders", it) } }, onPlace = { filter = LibraryFilter(it) },
                            onOrganize = { organizing = it }, picked = marked, onPick = { picked = it }, onRename = { renameID = it }, onDelete = { deleteIDs = it }, inView = started && !splashShown && !introShown,
                            update = update, postponeUpdate = app.updates::postpone,
                            downloadUpdate = { app.updates.download(updateDialog) { canOpenUpdate && hasWindowFocus() } },
                            restartUpdate = { if (canOpenUpdate && hasWindowFocus()) app.updates.restart() })
                    }
                    if (screen.place != Place.Library && screen.place != Place.Reader) Column(motion.entrance(Modifier
                        .graphicsLayer { alpha = if (motion.spreadingOverLibrary) 0f else 1f }
                        .widthIn(max = if (modelScene || screen.place == Place.Recorder || screen.place == Place.Saved || screen.place == Place.Transcribing) Dp.Unspecified else 680.dp).fillMaxSize())) {
                    when {
                        recorder -> {
                            val recorded = app.recordedFrames.collectAsStateWithLifecycle()
                            val frames = { if (activeMic) recorded.value else pausedDraft?.frames ?: 0L }
                            val live by app.micLive.collectAsStateWithLifecycle()
                            BackHandler { if (activeMic) leaveMic() else if (!busy) leavePaused() }
                            Recorder(activeMic, live && activeMic, op?.pausing == true, busy && !activeMic,
                                frames, app.levels, { recorderWave = it }, noticeParts, pausedDraft?.canResume ?: true,
                                back = if (!activeMic) ({ leavePaused() }) else null,
                                pause = { op?.let { app.command(CaptureService::class.java, it.id, PAUSE) } },
                                resume = { pausedDraft?.let { capture(it.id) } }, discard = { discardMic(frames()) },
                                save = {
                                    if (activeMic) op?.let { app.command(CaptureService::class.java, it.id, SAVE) }
                                    else pausedDraft?.let { saveDraft(it.id) }
                                })
                        }
                        modelsOpen && (state.loaded || state.loadFailed) -> {
                            val attempt = preparation
                            val candidate = preparingModel
                            if (candidate != null && attempt != null) ModelPreparationScreen(candidate, attempt, reading,
                                cancel = app.preparation::cancel,
                                retry = { if ((attempt as? Preparation.Failed)?.online == true) prepareModel(candidate.id) else pickPack(candidate.id) },
                                later = back)
                            else NotebookModels(if (onboardingModels) transcriptionModels else modelChoices,
                                state.packs, state.paces, state.freeModelSpace, !busy && state.freeModelSpace != null, preferredModel, recommendedModel?.id,
                                download = { prepareModel(it.id) }, install = { pickPack(it.id) },
                                select = { if (onboardingModels && introduced) completeIntroModel(it.id) else selectPrepared(it.id) },
                                remove = { removeModelID = it.id }, later = if (onboardingModels && !busy) ({ if (introduced) finishIntroduction(); leaveModels() }) else null,
                                readerModel = if (setup && !onboardingModels) ({
                                    ReaderModelCard(state.readerModelUnsupported, state.readerModelInstalled, !busy, download = app.readerGeneration::download, install = { readerModelPicker.launch(arrayOf("*/*")) },
                                        remove = { removeReaderModel = true }, linkFailed = { app.notices.value = getString(R.string.external_link_failed) })
                                }) else null)
                        }
                        page != null -> key(page, license) {
                            when (page) {
                                SettingsPage.Home -> NotebookSettings(appearance, choose = {
                                    appearance = it
                                    preferences.edit { putString("appearance", it.name) }
                                }, go = { diagnosticRun = null; page = it }, models = { setup = true }, notifications = ::notifications)
                                SettingsPage.About -> NotebookAbout(state.models, if (notesFor(BuildConfig.VERSION_CODE) != null) ({ whatsNew = true }) else null, { page = SettingsPage.Licenses },
                                    linkFailed = { app.notices.value = getString(R.string.external_link_failed) })
                                SettingsPage.Licenses -> NotebookLicenses { license = it; page = SettingsPage.License }
                                SettingsPage.License -> NotebookLicense(license)
                                SettingsPage.VoiceProfiles -> NotebookVoiceProfiles(app.voiceIdentity)
                                SettingsPage.Diagnostics -> NotebookDiagnostics(app, diagnosticRun, preferredModel, rev, !busy, wordTimings,
                                    changeTimings = { wordTimings = it; preferences.edit { putBoolean("benchmarkWordTimings", it) } },
                                    export = { exportID = it; exportDialog = true }, session = {
                                        app.main.launch {
                                            val intent = app.shareSession()
                                            if (intent == null || !runCatching { startActivity(intent) }.isSuccess)
                                                app.notices.value = getString(R.string.session_share_failed)
                                        }
                                    })
                                else -> Unit
                            }
                        }
                        activeASR && clip != null -> {
                            // Never show the previous version's text while the new run loads.
                            val current = run?.takeIf { wanted.run == null || it.id == wanted.run }
                            TranscribingScreen(clip, state.waveform, { app.clips.measureWaveform(clip) }, current, state.lines.takeIf { current != null }.orEmpty(),
                            preparing = op?.fraction == null, pausing = op?.pausing == true, backgroundControls = asrControls, palette = reading, notice = noticeParts,
                            pause = { op?.let { app.command(TranscribeService::class.java, it.id, PAUSE) } })
                        }
                        wanted.review == Review.Recorded && !state.loadFailed -> RecordedWave(app.levels, state.clip?.takeIf { it.id == wanted.clip },
                            state.waveform.takeIf { state.clip?.id == wanted.clip }.orEmpty(), recorderWave, reading, raised = raisedClip == wanted.clip,
                            onBlue = { savedBlue = it }) { raisedClip = wanted.clip }
                        state.loadFailed -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text(stringResource(R.string.library_load_failed))
                        }
                        else -> SlowLoading()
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
                                    download = app.readerGeneration::download, install = { readerModelPicker.launch(arrayOf("*/*")) },
                                    summarize = if (modelReady && !notes.summaryDeclined) ({ app.readerGeneration.generate(finished, notes.edit, summary = true) }) else null,
                                    suggestTitle = if (modelReady && clip.title == null) ({ app.readerGeneration.generate(finished, notes.edit, summary = false) }) else null,
                                    acceptTitle = { title ->
                                        app.local("rename", getString(R.string.saving_title), getString(R.string.rename_failed)) {
                                            val current = app.journal.readerNotes(finished.id)
                                            check(current.edit == notes.edit && current.title == title && app.clips.get(clip.id)?.title == null)
                                            check(app.rename(clip.id, title))
                                        }
                                    }, editTitle = { editingSuggestion = true; renameID = clip.id }, dismissTitle = {
                                        app.main.launch {
                                            val ok = withContext(Dispatchers.IO) { runCatching { app.journal.saveSuggestedTitle(finished.id, notes.edit, null) }.getOrDefault(false) }
                                            if (ok) app.changed() else app.notices.value = getString(R.string.title_suggestion_dismiss_failed)
                                        }
                                    })
                            }
                            val speakerActions = run?.takeIf { it.done && hasSpeech }?.let { completed ->
                                ReaderSpeakerActions(state.speakers, state.people.orEmpty(), SPEAKER_MODEL in state.ready,
                                    state.models.firstOrNull(Model::speakers)?.bytes ?: 0L,
                                    download = { setup = true; app.preparation.start(SPEAKER_MODEL) },
                                    separate = {
                                        app.serviceStart(TranscribeService::class.java, "asr", getString(R.string.speaker_separating)) {
                                            putExtra("clip", clip.id); putExtra("model", completed.model); putExtra("run", completed.id)
                                            putExtra("speakersOnly", true)
                                        }
                                    })
                            }
                            NotebookReader(app, clip, state.waveform, motion.closing, motion.continued, { motion.cover }, run?.id, lines, state.moments, state.organization.tags(clip.id), { organizing = Organize(OrganizeKind.Tags, arrayListOf(clip.id)) }, readerView.line, !busy && deleteIDs.isEmpty(), reading, back,
                                sheet = readerSheet, playbackBottom = playbackBottom, noteActions = noteActions, speakerActions = speakerActions,
                                onExport = if (run != null && lines.isNotEmpty()) ({ transcriptRunID = run.id; transcriptOptions = true }) else null,
                                reportError = { app.notices.value = getString(R.string.playback_failed) }, menuItems = { dismiss ->
                                    NotebookMenuItem(stringResource(R.string.rename)) { dismiss(); renameID = clip.id }
                                    if (run != null) {
                                        NotebookMenuItem(stringResource(R.string.transcribe_again)) {
                                            dismiss(); openRetranscribe(clip, run)
                                        }
                                        NotebookMenuItem(stringResource(R.string.transcription_details)) {
                                            dismiss(); diagnosticRun = run.id; page = SettingsPage.Diagnostics
                                        }
                                    }
                                    NotebookMenuItem(stringResource(R.string.models)) { dismiss(); setup = true }
                                    NotebookMenuItem(stringResource(R.string.delete_recording)) { dismiss(); deleteIDs = listOf(clip.id) }
                                }, controls = if (run?.done == true && state.runs.size == 1 && lines.isNotEmpty()) null else ({
                                    if (run != null && !run.done) Text(stringResource(R.string.saved_through, notebookTime(run.completedSeconds)))
                                    if (run?.done == false && !resumable) Text(stringResource(R.string.version_cannot_resume))
                                    if (run?.done == true && lines.isEmpty()) Text(stringResource(R.string.no_speech))
                                    when {
                                        run == null && preferredReady != null -> {
                                            TranscriptionEstimate(state.paces[preferredReady.id], clip.duration)
                                            Button(enabled = !busy, colors = cobaltButton(), onClick = { app.startRun(clip, preferredReady, null) }) {
                                                Text(stringResource(R.string.transcribe))
                                            }
                                        }
                                        run == null -> TextButton(onClick = { setup = true }, enabled = !busy) { Text(stringResource(R.string.choose_model)) }
                                        resumeModel != null -> {
                                            TranscriptionEstimate(state.paces[resumeModel.id], run.duration - run.completedSeconds)
                                            Button(enabled = !busy, colors = cobaltButton(), onClick = { app.startRun(clip, resumeModel, run) }) {
                                                Text(stringResource(R.string.resume_from, notebookTime(run.completedSeconds)))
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
                                    if (state.runs.size > 1) RunMenu(run, state.runs, state.models) { r -> app.selection.value = Selection(clip.id, r.id) }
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
                leave = ::leaveIntroduction, active = introShown, readyModelName = readyName, smallestModelBytes = smallestModelBytes)
        }
        AnimatedVisibility(page == SettingsPage.Welcome, enter = fadeIn(tween(180)), exit = fadeOut(tween(180))) {
            val again = rememberSaveable(saver = Introduction.Saver) { Introduction() }
            LaunchedEffect(Unit) { again.run() }
            LaunchedEffect(Unit) { if (again.step == Step.Launch) { delay(200); again.go(Step.Welcome) } }
            Onboarding(again, reading, revisit = true, model = null, preparation = null, downloadable = false, record = { null },
                download = { }, cancel = { }, dismiss = { }, others = { }, leave = { if (page == SettingsPage.Welcome) page = SettingsPage.Home })
        }
        if (clip != null && review != null && !busy && !modelsOpen && page == null && (review != Review.Recorded || raisedClip == clip.id)) {
            val close = { app.selection.value = Selection(); searching = false; query = "" }
            val continuing = run?.takeIf { resumable && it.model == preferredReady?.id }
            SaveReviewSheet(app, clip, state.organization, state.people, review, close, ready = preferredReady != null,
                pace = state.paces[preferredReady?.id], remaining = clip.duration - (continuing?.completedSeconds ?: 0.0), transcribe = {
                if (preferredReady == null) setup = true
                else {
                    searching = false; query = ""
                    app.selection.value = selected.copy(review = null)
                    app.startRun(clip, preferredReady, continuing)
                }
            })
        }
        if (discardDraftID != null || discardCaptureToken != null) {
            val cancel = { discardDraftID = null; discardCaptureToken = null }
            val canDiscard = if (discardCaptureToken != null) op?.let { it.kind == "mic" && it.id == discardCaptureToken && !it.pausing } == true else !busy
            AlertDialog(onDismissRequest = cancel, title = { Text(stringResource(R.string.discard_draft)) },
                text = { Text(stringResource(R.string.discard_draft_detail)) },
                confirmButton = { TextButton(enabled = canDiscard, onClick = {
                    val live = discardCaptureToken
                    val draft = discardDraftID
                    cancel()
                    if (live != null) app.command(CaptureService::class.java, live, DISCARD) else draft?.let(::discardDraft)
                }) { Text(stringResource(R.string.discard), color = if (canDiscard) theme.error else Color.Unspecified) } },
                dismissButton = { TextButton(onClick = cancel) { Text(stringResource(R.string.keep_draft)) } })
        }
        val packToRemove = state.models.firstOrNull { it.id == removeModelID }
        if (packToRemove != null && setup) AlertDialog(onDismissRequest = { removeModelID = null },
            title = { Text(if (packToRemove.speakers) stringResource(R.string.speaker_remove_model) else stringResource(R.string.model_remove_title, packToRemove.displayName)) },
            text = { Text(stringResource(if (packToRemove.speakers) R.string.speaker_kept else R.string.model_remove_detail)) },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    removeModelID = null
                    app.local("remove-model", getString(R.string.model_removing), getString(R.string.model_remove_failed)) {
                        app.models.remove(packToRemove)
                        withContext(Dispatchers.Main.immediate) {
                            if (preferredModel == packToRemove.id) {
                                preferredModel = ""
                                preferences.edit { remove("model") }
                            }
                            app.notices.value = getString(R.string.model_removed)
                        }
                    }
                }) { Text(stringResource(R.string.model_remove), color = theme.error) }
            }, dismissButton = { TextButton(onClick = { removeModelID = null }) { Text(stringResource(R.string.model_keep)) } })
        if (whatsNew && (libraryFree || page == SettingsPage.About)) notesFor(BuildConfig.VERSION_CODE)?.let { notes ->
            WhatsNewSheet(notes) { whatsNew = false; markNotesSeen() }
        }
        if (filtering) FilterSheet(state.clips, state.organization, shown, close = { filtering = false }) { filter = it; picked = null; filtering = false }
        organizing?.let { request ->
            OrganizationSheet(app, request, state.clips, state.organization) { changed -> organizing = null; if (changed) picked = null }
        }
        if (askControls) AlertDialog(onDismissRequest = { askControls = false },
            title = { Text(stringResource(R.string.record_locked_title)) },
            text = { Text(stringResource(R.string.record_locked_detail)) },
            confirmButton = { TextButton(onClick = ::notifications) { Text(stringResource(R.string.record_locked_allow)) } },
            dismissButton = { TextButton(onClick = { askControls = false; captureNow(captureID) }) { Text(stringResource(R.string.record_locked_skip)) } })
        if (micBlocked) AlertDialog(onDismissRequest = { micBlocked = false },
            title = { Text(stringResource(R.string.mic_blocked_title)) },
            text = { Text(stringResource(R.string.mic_blocked_detail)) },
            confirmButton = { TextButton(onClick = {
                micBlocked = false
                startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            }) { Text(stringResource(R.string.mic_blocked_settings)) } },
            dismissButton = { TextButton(onClick = { micBlocked = false }) { Text(stringResource(R.string.not_now)) } })
        if (removeReaderModel && setup) AlertDialog(onDismissRequest = { removeReaderModel = false },
            title = { Text(stringResource(R.string.reader_model_remove_title)) }, text = { Text(stringResource(R.string.reader_model_remove_detail)) },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                removeReaderModel = false
                app.local("reader-remove", getString(R.string.model_removing), getString(R.string.model_remove_failed)) { app.readerModel.remove() }
            }) { Text(stringResource(R.string.model_remove), color = theme.error) } },
            dismissButton = { TextButton(onClick = { removeReaderModel = false }) { Text(stringResource(R.string.model_keep)) } })
        state.clips.firstOrNull { it.id == renameID }?.let {
            RenameDialog(app, it, suggested = state.notes.title.takeIf { editingSuggestion }) {
                renameID = null; editingSuggestion = false; picked = null
            }
        }
        val deleting = state.clips.filter { it.id in deleteIDs }
        if (deleting.isNotEmpty()) AlertDialog(onDismissRequest = { deleteIDs = emptyList() },
            title = { Text(deleting.singleOrNull()?.let { stringResource(R.string.delete_title, recordingTitle(it)) }
                ?: pluralStringResource(R.plurals.delete_title_many, deleting.size, deleting.size)) },
            text = { Text(stringResource(R.string.delete_detail)) },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                deleteIDs = emptyList()
                picked = null
                app.deleteRecordings(deleting.map(Clip::id))
            }) { Text(stringResource(R.string.delete), color = theme.error) } },
            dismissButton = { TextButton(onClick = { deleteIDs = emptyList() }) { Text(stringResource(R.string.cancel)) } })
        if (transcriptOptions && clip != null && run?.id == transcriptRunID && !busy) {
            val exportTitle = recordingTitle(clip)
            ExportSheet(app, run, format, includeTimes, onFormat = { formatName = it.name }, onTimes = { includeTimes = it }, close = { transcriptOptions = false },
                save = {
                    transcriptOptions = false
                    transcriptPicker.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType(format.mime).putExtra(Intent.EXTRA_TITLE, app.transcriptName(exportTitle, run.done, format)))
                })
        }
        if (exportDialog) AlertDialog(onDismissRequest = { exportDialog = false }, title = { Text(stringResource(R.string.measurements_save)) },
            text = { Text(stringResource(R.string.measurements_warning)) },
            confirmButton = { TextButton(onClick = { exportDialog = false; exportText = false; exportPicker.launch("amico-$exportID.json") }) { Text(stringResource(R.string.metrics_only)) } },
            dismissButton = { TextButton(onClick = { exportDialog = false; exportText = true; exportPicker.launch("amico-$exportID.json") }) { Text(stringResource(R.string.metrics_with_text)) } })
        if (reader && repeatOpen) {
            val candidate = transcriptionModels.firstOrNull { it.id == retranscribeModel }
            RetranscribeSheet(clip, transcriptionModels, candidate, state.ready, state.paces[candidate?.id], !busy, close = ::closeRetranscribe,
                select = { retranscribeModel = it.id },
                transcribe = { model ->
                    closeRetranscribe()
                    rememberModel(model.id)
                    app.startRun(clip, model, null)
                }, download = { app.preparation.start(it.id) }, install = { pickPack(it.id) })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun SaveReviewSheet(app: PhaseApp, clip: Clip, organization: LibraryOrganization, savedPeople: List<String>?,
                            review: Review, close: () -> Unit, ready: Boolean, pace: TranscriptionPace?, remaining: Double, transcribe: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val current = recordingTitle(clip)
    var title by rememberSaveable(clip.id, stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(current, TextRange(current.length))) }
    var people by rememberSaveable(clip.id) { mutableStateOf(ArrayList(savedPeople.orEmpty())) }
    var peopleEdited by rememberSaveable(clip.id) { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    // Read state when called: the sheet can hold a callback from an earlier composition.
    fun canSave() = title.text.isNotBlank() && !saving
    fun saveThen(next: () -> Unit, dismissing: Boolean = false) {
        if (saving || (!dismissing && !canSave())) return
        saving = true
        app.main.launch {
            val keepPeople = peopleEdited || review == Review.Recorded
            val peopleOk = !keepPeople || app.savePeople(clip.id, people.toList())
            // An untouched title stays automatic. An empty field cannot erase an existing title.
            val titleOk = title.text.isBlank() || title.text.trim() == current || app.rename(clip.id, title.text)
            saving = false
            if (peopleOk && titleOk) next() else failed = true
        }
    }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = { saveThen(close, dismissing = true) }, sheetState = sheet, containerColor = colors.surface, scrimColor = if (review == Review.Recorded) Color.Transparent else colors.scrim.copy(alpha = .32f),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        val barHeight = WindowInsets.statusBars.getTop(LocalDensity.current)
        // A tall sheet, or one lifted by the keyboard, covers the blue behind the status bar.
        val covered by remember(barHeight) { derivedStateOf { runCatching { sheet.requireOffset() }.getOrDefault(Float.MAX_VALUE) < barHeight / 2f } }
        SheetBars(blueTop = review == Review.Recorded && !covered)
        val details: @Composable () -> Unit = {
            val heading = when (review) {
                Review.Imported -> R.string.new_transcription
                Review.Shared -> R.string.shared_audio
                Review.Recorded -> R.string.recording_saved
            }
            Text(stringResource(heading), style = MaterialTheme.typography.headlineSmall)
            if (review == Review.Recorded) Text(stringResource(R.string.speaker_audio_safe), color = colors.onSurfaceVariant)
            if (review != Review.Recorded) Surface(color = colors.surfaceContainerHigh, shape = RoundedCornerShape(16.dp)) {
                Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CompositionLocalProvider(LocalContentColor provides colors.primary) { NotebookIcon(Glyph.Audio) }
                    Text(clip.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    Text(notebookTime(clip.duration), fontFamily = plexMono, color = colors.onSurfaceVariant)
                }
            }
            val keyboard = LocalSoftwareKeyboardController.current
            TitleField(title, done = { keyboard?.hide() }) { title = it }
            if (failed) Text(stringResource(R.string.speaker_save_failed), color = colors.error)
            FolderMenu(app, clip, organization)
            TagCard(app, clip, organization)
            PeopleChips(people, { people = ArrayList(it); peopleEdited = true }, enabled = !saving)
            if (review != Review.Recorded) Text(stringResource(R.string.saved_on_phone), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
        val actions: @Composable (Modifier) -> Unit = { modifier ->
            Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (ready) pace?.estimate(remaining)?.let {
                    Text(stringResource(R.string.asr_estimate_short, notebookTime(it)), Modifier.fillMaxWidth(), color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                }
                SideBySide {
                    FilledTonalButton(onClick = { saveThen(close) }, enabled = canSave(), modifier = Modifier.heightIn(min = 52.dp)) {
                        Text(stringResource(R.string.not_now))
                    }
                    Button(onClick = { saveThen(transcribe) }, enabled = canSave(), modifier = Modifier.heightIn(min = 52.dp), colors = cobaltButton()) {
                        Text(stringResource(if (ready) R.string.transcribe else R.string.choose_model))
                    }
                }
            }
        }
        // On its side the phone is too short for one column: the buttons would start below the edge.
        if (phoneLandscape()) Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(Modifier.weight(1.2f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { details() }
            actions(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp))
        } else Column(Modifier.fillMaxWidth()) {
            // The buttons stay in reach; only the details scroll.
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) { details() }
            HorizontalDivider(color = colors.outlineVariant)
            actions(Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 16.dp))
        }
    }
}

@Composable private fun RunMenu(current: Run?, runs: List<Run>, models: List<Model>, select: (Run) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Text(stringResource(R.string.dropdown_label, stringResource(R.string.versions))) }
        NotebookMenu(expanded = open, onDismissRequest = { open = false }) {
            runs.forEachIndexed { index, run ->
                val name = models.firstOrNull { it.id == run.model }?.displayName ?: run.model
                val status = if (run.done) stringResource(R.string.version_complete) else stringResource(R.string.saved_through, notebookTime(run.completedSeconds))
                NotebookMenuItem(stringResource(R.string.version_item, runs.size - index, name, status),
                    onClick = { open = false; select(run) },
                    trailingIcon = if (run.id == current?.id) ({ NotebookIcon(Glyph.Check) }) else null)
            }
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
