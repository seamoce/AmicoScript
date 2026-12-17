package org.amicoscript.phase0

import android.Manifest
import android.app.Activity
import android.app.Service
import android.content.Context.MODE_PRIVATE
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val app get() = application as PhaseApp
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false // Our surfaces extend behind the system bars.
        receive(intent)
        setContent { Workbench(app) }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); receive(intent) }
    override fun onStart() { super.onStart(); app.visible = true }
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) { app.visible = false; app.onHidden?.invoke() }
    }

    private fun receive(incoming: Intent?) {
        if (incoming?.action != Intent.ACTION_SEND) return
        setIntent(Intent(this, MainActivity::class.java))
        val uri = runCatching {
            if (Build.VERSION.SDK_INT >= 33) incoming.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") incoming.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        }.getOrNull() ?: incoming.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
        if (uri == null) app.notices.value = "No audio was shared."
        else importAudio(app, uri, Review.Shared)
    }
}

private fun importAudio(app: PhaseApp, uri: Uri, review: Review) {
    if (app.operation.value != null) {
        app.notices.value = "Finish or pause the current operation, then import again."
        return
    }
    app.local("import", "Copying and preparing audio…", "Could not import audio. Check its format, access and free space.") {
        app.select(app.clips.importUri(app.contentResolver, uri), review)
    }
}

private fun PhaseApp.command(type: Class<out Service>, id: String, action: String) {
    startService(Intent(this, type).setAction(action).putExtra(EXTRA_TOKEN, id))
}
private fun PhaseApp.startRun(clip: Clip, model: Model, run: Run?) {
    serviceStart(TranscribeService::class.java, "asr", "Loading model…") {
        putExtra("clip", clip.id); putExtra("model", model.id); run?.let { putExtra("run", it.id) }
    }
}

private data class Snapshot(val models: List<Model> = emptyList(), val ready: Set<String> = emptySet(),
                            val packs: Map<String, PackStorage> = emptyMap(), val freeModelSpace: Long? = null,
                            val clips: List<Clip> = emptyList(), val drafts: List<PendingDraft> = emptyList(),
                            val organization: LibraryOrganization = LibraryOrganization(),
                            val clip: Clip? = null, val runs: List<Run> = emptyList(), val run: Run? = null, val lines: List<Line> = emptyList(),
                            val loaded: Boolean = false)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun MainActivity.Workbench(app: PhaseApp) {
    val dark = isSystemInDarkTheme()
    val theme = if (dark) notebookDark else notebookLight
    val reading = remember(dark) { ReadingPalette(dark) }
    val preferences = remember { getSharedPreferences("notebook", MODE_PRIVATE) }
    var welcomed by rememberSaveable { mutableStateOf(preferences.getBoolean("welcomed", false)) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val rev by app.revision.collectAsStateWithLifecycle()
    val selected by app.selection.collectAsStateWithLifecycle()
    val op by app.operation.collectAsStateWithLifecycle()
    val pausedDraft by app.pausedCapture.collectAsStateWithLifecycle()
    val message by app.notices.collectAsStateWithLifecycle()
    var modelID by rememberSaveable { mutableStateOf("") }
    var packID by rememberSaveable { mutableStateOf("") }
    var setup by rememberSaveable { mutableStateOf(false) }
    var discardCaptureToken by rememberSaveable { mutableStateOf<String?>(null) }
    var discardDraftID by rememberSaveable { mutableStateOf<String?>(null) }
    var removeModelID by rememberSaveable { mutableStateOf<String?>(null) }
    var captureID by rememberSaveable { mutableStateOf<String?>(null) }
    var exportID by rememberSaveable { mutableStateOf("") }
    var exportText by rememberSaveable { mutableStateOf(false) }
    var exportDialog by rememberSaveable { mutableStateOf(false) }
    var transcriptOptions by rememberSaveable { mutableStateOf(false) }
    var transcriptRunID by rememberSaveable { mutableStateOf("") }
    var formatName by rememberSaveable { mutableStateOf(TranscriptFormat.TXT.name) }
    var includeTimes by rememberSaveable { mutableStateOf(true) }
    var deleteIDs by rememberSaveable { mutableStateOf(listOf<String>()) }
    var renameID by rememberSaveable { mutableStateOf<String?>(null) }
    var picked by rememberSaveable { mutableStateOf(listOf<String>()) }
    var filter by rememberSaveable { mutableStateOf<LibraryFilter?>(null) }
    var filtering by rememberSaveable { mutableStateOf(false) }
    var organizing by rememberSaveable { mutableStateOf<Organize?>(null) }
    val format = TranscriptFormat.valueOf(formatName)
    var notificationRefresh by remember { mutableIntStateOf(0) }
    val asrControls = remember(rev, notificationRefresh) { app.controls(ASR_CHANNEL) }
    val micControls = remember(rev, notificationRefresh) { app.controls(MIC_CHANNEL) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val watcher = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) notificationRefresh++ }
        lifecycle.addObserver(watcher)
        onDispose { lifecycle.removeObserver(watcher) }
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notificationRefresh++ }
    fun captureNow(draft: String?) {
        if (app.operation.value != null) return
        app.notifications.cancel(MIC_NOTIFICATION)
        app.serviceStart(CaptureService::class.java, "mic", "Opening microphone…") { draft?.let { putExtra("draft", it) } }
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) captureNow(captureID)
        else app.notices.value = "Microphone permission denied. Import still works."
    }
    fun capture(draft: String?) {
        captureID = draft
        if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) captureNow(draft)
        else micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { uri -> importAudio(app, uri, Review.Imported) } }
    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && packID.isNotBlank()) {
            val key = packID
            app.local("model", "Checking model pack…", "Could not prepare that pack. Check the selected model, file and free space.") { id ->
                val model = app.models.get(key)
                app.models.prepare(model, uri, { bytes -> app.update(id, "Verifying model pack…", bytes.toFloat() / model.bytes) },
                    { app.update(id, "Testing native model load…") })
                val prior = app.selection.value
                val sameRun = prior.run?.let(app.journal::run)?.model == key
                withContext(Dispatchers.Main.immediate) {
                    modelID = key
                    if (!sameRun && app.selection.value == prior) app.selection.value = prior.copy(run = null, line = null)
                    setup = false
                    app.notices.value = "${model.label} is ready offline."
                }
            }
        }
    }
    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) app.export(exportID, uri, exportText)
    }
    val transcriptPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) result.data?.data?.let { uri ->
            app.exportTranscript(transcriptRunID, uri, format, includeTimes)
        }
    }
    val state by produceState(Snapshot(), rev, selected, modelID, setup) {
        value = withContext(Dispatchers.IO) {
            try {
                val clips = app.clips.list().sortedWith(compareByDescending<Clip> { it.createdAt != null }.thenByDescending { it.createdAt })
                val clip = clips.firstOrNull { it.id == selected.clip }
                val runs = clip?.let { app.journal.runsFor(it.id) }.orEmpty()
                val run = if (selected.run != null) runs.firstOrNull { it.id == selected.run }
                    else runs.firstOrNull { modelID.isEmpty() || it.model == modelID }
                val models = app.models
                val packs = if (setup) models.items.associate { it.id to models.storage(it) } else emptyMap()
                Snapshot(models = models.items, ready = models.items.filter(models::ready).map(Model::id).toSet(),
                    packs = packs, freeModelSpace = if (setup) models.freeBytes() else null,
                    clips = clips, drafts = app.drafts.pending(), organization = app.journal.organization.snapshot(), clip = clip, runs = runs, run = run,
                    lines = run?.let { app.journal.lines(it.id) }.orEmpty(), loaded = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                app.notices.value = "Saved work could not be loaded. Restart the app before continuing."
                Snapshot()
            }
        }
    }
    val busy = op != null
    val clip = state.clip?.takeIf { it.id == selected.clip }
    val review = selected.review
    // A filter or selection must not hide the recording that was just added.
    LaunchedEffect(review) { if (review != null) { filter = null; picked = emptyList() } }
    LaunchedEffect(state) { if (state.loaded && filter?.let(state.organization::offers) == false) filter = null }
    val activeASR = op?.kind == "asr"
    val activeMic = op?.kind == "mic"
    val recorder = activeMic || (pausedDraft != null && selected.clip == null && !setup)
    val reader = clip != null && review == null && !setup && !activeASR && !recorder
    val welcome = !welcomed && state.loaded && state.clips.isEmpty() && state.drafts.isEmpty() && state.ready.isEmpty() &&
        !setup && !recorder && !busy && message == null
    val run = state.run?.takeIf {
        it.clip == clip?.id && (if (selected.run != null) it.id == selected.run else modelID.isEmpty() || it.model == modelID)
    }
    val model = state.models.firstOrNull { it.id == (run?.model ?: modelID) }
    val ready = model?.id in state.ready
    val resumable = run != null && !run.done && run.revision == model?.revision && run.version == CHECKPOINT_VERSION
    val back = { if (setup) setup = false else app.selection.value = Selection() }
    fun clearPaused(draft: String) {
        app.pausedCapture.value?.takeIf { it.id == draft }?.let { app.pausedCapture.compareAndSet(it, null) }
    }
    fun leavePaused() { app.pausedCapture.value = null }
    fun saveDraft(draft: String) {
        app.local("save", getString(R.string.saving_draft), getString(R.string.save_draft_failed)) {
            val saved = app.drafts.save(draft)
            clearPaused(draft)
            app.notifications.cancel(MIC_NOTIFICATION)
            app.select(saved, Review.Recorded)
        }
    }
    fun discardDraft(draft: String) {
        app.local("discard", getString(R.string.discarding_draft), getString(R.string.discard_draft_failed)) {
            try { app.drafts.discard(draft) }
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
    BackHandler((clip != null || setup) && !activeASR && !recorder && !busy) { back() }
    val view = LocalView.current
    DisposableEffect(view, activeASR) {
        view.keepScreenOn = activeASR
        onDispose { view.keepScreenOn = false }
    }
    SideEffect {
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !dark && !reader
            isAppearanceLightNavigationBars = !dark
        }
    }

    MaterialTheme(theme, typography = notebookType) {
        if (welcome) {
            WelcomeScreen {
                welcomed = true
                preferences.edit().putBoolean("welcomed", true).apply()
                setup = true
            }
            return@MaterialTheme
        }
        Scaffold(containerColor = theme.surface, contentColor = theme.onSurface,
            topBar = {
                if (setup) TopAppBar(title = { Text(stringResource(R.string.models)) }, navigationIcon = {
                    NotebookIconButton(Glyph.Back, R.string.back, !busy, back)
                }) else if (reader) {
                    Spacer(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(reading.field))
                }
            }
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding).imePadding(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 680.dp).fillMaxSize()) {
                    message?.let {
                        Surface(color = theme.secondaryContainer, contentColor = theme.onSecondaryContainer) {
                            Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(it, Modifier.weight(1f).padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
                                TextButton(onClick = { app.notices.value = null }) { Text("Dismiss") }
                            }
                        }
                    }
                    if (op != null && !activeASR && !activeMic) {
                        Surface(color = theme.surface, contentColor = theme.onSurface) {
                            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                                Text(op?.message.orEmpty())
                                op?.fraction?.let { fraction -> LinearProgressIndicator(progress = { fraction.coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(top = 8.dp)) }
                            }
                        }
                    }
                    when {
                        recorder -> {
                            val frames by app.recordedFrames.collectAsStateWithLifecycle()
                            val level by app.level.collectAsStateWithLifecycle()
                            val live by app.micLive.collectAsStateWithLifecycle()
                            BackHandler { if (activeMic) discardMic(frames) else if (!busy) leavePaused() }
                            Recorder(activeMic, live && activeMic, op?.pausing == true, busy && !activeMic,
                                if (activeMic) frames else pausedDraft?.frames ?: 0L, level, pausedDraft?.canResume ?: true,
                                back = if (!activeMic) ({ leavePaused() }) else null,
                                pause = { op?.let { app.command(CaptureService::class.java, it.id, PAUSE) } },
                                resume = { pausedDraft?.let { capture(it.id) } }, discard = { discardMic(frames) },
                                save = {
                                    if (activeMic) op?.let { app.command(CaptureService::class.java, it.id, SAVE) }
                                    else pausedDraft?.let { saveDraft(it.id) }
                                })
                        }
                        setup -> NotebookModels(state.models, state.packs, state.freeModelSpace, !busy && state.freeModelSpace != null,
                            install = { candidate ->
                                packID = candidate.id
                                modelPicker.launch(arrayOf("application/zip", "application/octet-stream"))
                            }, select = { candidate ->
                                modelID = candidate.id
                                if (run?.model != candidate.id) app.selection.value = selected.copy(run = null, line = null)
                                setup = false
                            }, remove = { removeModelID = it.id })
                        activeASR && clip != null -> TranscribingScreen(clip, run, state.lines.takeIf { run != null }.orEmpty(),
                            preparing = op?.fraction == null, pausing = op?.pausing == true, backgroundControls = asrControls, palette = reading,
                            pause = { op?.let { app.command(TranscribeService::class.java, it.id, PAUSE) } })
                        reader -> key(clip.id, run?.id) {
                            val lines = state.lines.takeIf { run != null }.orEmpty()
                            NotebookReader(clip, lines, selected.line, !busy && deleteIDs.isEmpty(), reading, back,
                                onExport = if (run != null && lines.isNotEmpty()) ({ transcriptRunID = run.id; transcriptOptions = true }) else null,
                                reportError = { app.notices.value = "Playback could not open this audio." }, menu = {
                                    var actions by remember { mutableStateOf(false) }
                                    Box {
                                        NotebookIconButton(Glyph.More, R.string.more, !busy) { actions = true }
                                        DropdownMenu(expanded = actions, onDismissRequest = { actions = false }) {
                                            if (run != null) {
                                                DropdownMenuItem(text = { Text("Export benchmark") }, onClick = { actions = false; exportID = run.id; exportDialog = true })
                                                if (run.done) DropdownMenuItem(text = { Text("New trial") }, enabled = ready && model != null,
                                                    onClick = { actions = false; model?.let { app.startRun(clip, it, null) } })
                                            }
                                            DropdownMenuItem(text = { Text(stringResource(R.string.models)) }, onClick = { actions = false; setup = true })
                                            DropdownMenuItem(text = { Text(stringResource(R.string.rename)) }, onClick = { actions = false; renameID = clip.id })
                                            DropdownMenuItem(text = { Text(stringResource(R.string.delete_recording)) }, onClick = { actions = false; deleteIDs = listOf(clip.id) })
                                        }
                                    }
                                }, controls = if (run?.done == true && state.runs.size == 1 && lines.isNotEmpty()) null else ({
                                    ModelMenu(model?.label ?: stringResource(R.string.choose_model), state.models, state.ready, !busy) { chosen ->
                                        modelID = chosen.id
                                        app.selection.value = selected.copy(run = null, line = null)
                                    }
                                    if (!ready) {
                                        if (resumable) Text(stringResource(R.string.model_reinstall_to_resume, model.label))
                                        TextButton(onClick = { setup = true }, enabled = !busy) { Text(stringResource(R.string.prepare_model)) }
                                    }
                                    if (run != null && !run.done) Text(stringResource(R.string.saved_through, notebookTime(run.completedSeconds)))
                                    if (run?.done == false && !resumable) Text("This run needs its original model and checkpoint revision. Start a new trial to compare.")
                                    if (run?.done == true && lines.isEmpty()) Text(stringResource(R.string.no_speech))
                                    if (ready && model != null) Button(enabled = !busy, colors = cobaltButton(), onClick = { app.startRun(clip, model, run.takeIf { resumable }) }) {
                                        Text(if (resumable) stringResource(R.string.resume_from, notebookTime(run!!.completedSeconds))
                                            else if (run == null) stringResource(R.string.transcribe) else "New trial")
                                    }
                                    if (state.runs.size > 1) RunMenu(run, state.runs, state.models) { r -> modelID = r.model; app.selection.value = Selection(clip.id, r.id) }
                                }))
                        }
                        state.loaded && (selected.clip == null || review != null) -> Box(Modifier.fillMaxSize()) {
                            val inSearch = searching && review == null
                            val shown = filter?.takeIf(state.organization::offers)
                            val visible = remember(state, shown) { state.clips.filter { state.organization.includes(shown, it.id) } }
                            val marked = picked.filter { id -> visible.any { it.id == id } }
                            Column(Modifier.fillMaxSize()) {
                                NotebookLibrary(app, visible, state.drafts, rev, busy || review != null, asrControls && micControls,
                                    inSearch, query, onSearch = { searching = it; if (!it) query = "" }, onQuery = { query = it },
                                    onOpen = { app.selection.value = it },
                                    onImport = { importPicker.launch(arrayOf("audio/*", "application/ogg")) }, onModels = { setup = true },
                                    onNotifications = {
                                        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                                            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        else startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName))
                                    }, resumeDraft = ::capture, saveDraft = ::saveDraft, discardDraft = { discardDraftID = it },
                                    organization = state.organization, filter = shown, onFilter = { filtering = true }, clearFilter = { filter = null },
                                    onOrganize = { organizing = it }, picked = marked, onPick = { picked = it }, onRename = { renameID = it }, onDelete = { deleteIDs = it })
                            }
                            if (!searching && !busy && review == null && marked.isEmpty()) {
                                ExtendedFloatingActionButton(onClick = { capture(null) }, modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 16.dp),
                                    shape = CircleShape, containerColor = cobalt, contentColor = Color.White) {
                                    NotebookIcon(Glyph.Mic)
                                    Spacer(Modifier.width(12.dp))
                                    Text(stringResource(R.string.record))
                                }
                            }
                        }
                        message == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    }
                }
            }
        }
        if (clip != null && review != null && !busy && !setup) {
            val close = { app.selection.value = Selection(); searching = false; query = "" }
            SaveReviewSheet(app, clip, state.organization, review, close, ready, modelChoice = {
                ModelMenu(model?.label ?: stringResource(R.string.choose_model), state.models, state.ready, true) { item ->
                    modelID = item.id
                    app.selection.value = selected.copy(run = null)
                }
            }, transcribe = {
                searching = false; query = ""
                app.selection.value = selected.copy(review = null)
                if (ready && model != null) app.startRun(clip, model, run.takeIf { resumable }) else setup = true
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
            title = { Text(stringResource(R.string.model_remove_title, packToRemove.label)) },
            text = { Text(stringResource(R.string.model_remove_detail)) },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    removeModelID = null
                    app.local("remove-model", getString(R.string.model_removing), getString(R.string.model_remove_failed)) {
                        app.models.remove(packToRemove)
                        withContext(Dispatchers.Main.immediate) {
                            if (modelID == packToRemove.id) {
                                if (app.selection.value == selected && run?.model == packToRemove.id) {
                                    app.selection.value = selected.copy(run = run.id)
                                }
                                modelID = ""
                            }
                            app.notices.value = getString(R.string.model_removed)
                        }
                    }
                }) { Text(stringResource(R.string.model_remove), color = theme.error) }
            }, dismissButton = { TextButton(onClick = { removeModelID = null }) { Text(stringResource(R.string.model_keep)) } })
        if (filtering) FilterSheet(state.clips, state.organization, filter, close = { filtering = false }) { filter = it; picked = emptyList(); filtering = false }
        organizing?.let { request ->
            OrganizationSheet(app, request, state.clips, state.organization) { changed -> organizing = null; if (changed) picked = emptyList() }
        }
        state.clips.firstOrNull { it.id == renameID }?.let { RenameDialog(app, it) { renameID = null; picked = emptyList() } }
        val deleting = state.clips.filter { it.id in deleteIDs }
        if (deleting.isNotEmpty()) AlertDialog(onDismissRequest = { deleteIDs = emptyList() },
            title = { Text(deleting.singleOrNull()?.let { stringResource(R.string.delete_title, recordingTitle(it)) }
                ?: pluralStringResource(R.plurals.delete_title_many, deleting.size, deleting.size)) },
            text = { Text(stringResource(R.string.delete_detail)) },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                deleteIDs = emptyList()
                picked = emptyList()
                app.deleteRecordings(deleting.map(Clip::id))
            }) { Text(stringResource(R.string.delete), color = theme.error) } },
            dismissButton = { TextButton(onClick = { deleteIDs = emptyList() }) { Text(stringResource(R.string.cancel)) } })
        if (transcriptOptions && run?.id == transcriptRunID && !busy) {
            ModalBottomSheet(onDismissRequest = { transcriptOptions = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = theme.surface) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.export_transcript), style = MaterialTheme.typography.headlineSmall)
                    if (!run.done) Text("Partial transcript · saved through ${timeLabel(run.completedSeconds)}")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TranscriptFormat.entries.forEach { option ->
                            FilterChip(selected = format == option, onClick = { formatName = option.name }, label = { Text(option.label) })
                        }
                    }
                    if (format != TranscriptFormat.SRT) Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .toggleable(value = includeTimes, role = Role.Switch, onValueChange = { includeTimes = it }),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Include timestamps", Modifier.weight(1f))
                        Switch(checked = includeTimes, onCheckedChange = null)
                    } else Text("Subtitles always include timestamps.")
                    Text("Choose a local folder to keep the export on your phone. Cloud folders can upload it.",
                        style = MaterialTheme.typography.bodySmall)
                    Button(modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), colors = cobaltButton(), onClick = {
                        transcriptOptions = false
                        val suffix = if (run.done) "" else "-partial"
                        transcriptPicker.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                            .setType(format.mime).putExtra(Intent.EXTRA_TITLE, "amicoscript-transcript$suffix.${format.extension}"))
                    }) { Text("Save file") }
                }
            }
        }
        if (exportDialog) AlertDialog(onDismissRequest = { exportDialog = false }, title = { Text("Save benchmark JSON") },
            text = { Text("Metrics contain no audio or transcript text. For accuracy scoring, include transcript text only if you intend to export it. Choose a local folder; cloud providers can upload your export.") },
            confirmButton = { TextButton(onClick = { exportDialog = false; exportText = true; exportPicker.launch("amico-$exportID.json") }) { Text("Include text") } },
            dismissButton = { TextButton(onClick = { exportDialog = false; exportText = false; exportPicker.launch("amico-$exportID.json") }) { Text("Metrics only") } })
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun SaveReviewSheet(app: PhaseApp, clip: Clip, organization: LibraryOrganization, review: Review, close: () -> Unit, ready: Boolean,
                            modelChoice: @Composable () -> Unit, transcribe: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val current = recordingTitle(clip)
    var title by rememberSaveable(clip.id, stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(current, TextRange(current.length))) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    // Read state when called: the sheet can hold a callback from an earlier composition.
    fun canSave() = title.text.isNotBlank() && !saving
    fun edited() = title.text.trim() != current // An untouched title stays automatic.
    fun saveThen(next: () -> Unit) {
        if (!canSave()) return
        if (!edited()) return next()
        saving = true
        app.main.launch { if (app.rename(clip.id, title.text)) next() else { saving = false; failed = true } }
    }
    // The audio is already saved, so swiping the sheet away keeps a typed title too.
    fun dismiss() {
        if (canSave() && edited()) app.main.launch {
            if (!app.rename(clip.id, title.text)) app.notices.value = app.getString(R.string.rename_failed)
        }
        close()
    }
    ModalBottomSheet(onDismissRequest = { dismiss() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = colors.surface, scrimColor = colors.scrim.copy(alpha = .32f),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            val heading = when (review) {
                Review.Imported -> R.string.new_transcription
                Review.Shared -> R.string.shared_audio
                Review.Recorded -> R.string.recording_saved
            }
            Text(stringResource(heading), style = MaterialTheme.typography.headlineSmall)
            if (review != Review.Recorded) Surface(color = colors.surfaceContainerHigh, shape = RoundedCornerShape(16.dp)) {
                Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CompositionLocalProvider(LocalContentColor provides colors.primary) { NotebookIcon(Glyph.Audio) }
                    Text(clip.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    Text(notebookTime(clip.duration), fontFamily = plexMono, color = colors.onSurfaceVariant)
                }
            }
            val keyboard = LocalSoftwareKeyboardController.current
            TitleField(title, done = { keyboard?.hide() }) { title = it }
            if (failed) Text(stringResource(R.string.rename_failed), color = colors.error)
            FolderMenu(app, clip, organization)
            Text(stringResource(R.string.saved_on_phone), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            modelChoice()
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { saveThen(transcribe) }, enabled = canSave(), modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), colors = cobaltButton()) {
                    Text(stringResource(if (ready) R.string.transcribe else R.string.prepare_model))
                }
                FilledTonalButton(onClick = { saveThen(close) }, enabled = canSave(), modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.not_now)) }
            }
        }
    }
}

@Composable private fun ModelMenu(label: String, models: List<Model>, ready: Set<String>, enabled: Boolean, select: (Model) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) { Text("$label ▾") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            models.forEach { model -> DropdownMenuItem(text = { Text("${model.label}${if (model.id in ready) "" else " · not installed"}") }, onClick = { open = false; select(model) }) }
        }
    }
}
@Composable private fun RunMenu(current: Run?, runs: List<Run>, models: List<Model>, select: (Run) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Text("Saved trials ▾") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            runs.forEachIndexed { index, run ->
                val name = models.firstOrNull { it.id == run.model }?.label ?: run.model
                DropdownMenuItem(text = { Text("${runs.size - index} · $name · ${if (run.done) "Complete" else timeLabel(run.completedSeconds)}${if (run.id == current?.id) " ✓" else ""}") },
                    onClick = { open = false; select(run) })
            }
        }
    }
}
