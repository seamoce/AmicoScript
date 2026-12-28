package org.amicoscript.phase0

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

internal class ExportRequests(
    transcriptOpenState: MutableState<Boolean> = mutableStateOf(false),
    runState: MutableState<String> = mutableStateOf(""),
    formatState: MutableState<String> = mutableStateOf(TranscriptFormat.TXT.name),
    timesState: MutableState<Boolean> = mutableStateOf(true),
    measurementsOpenState: MutableState<Boolean> = mutableStateOf(false),
    attemptState: MutableState<String> = mutableStateOf(""),
    textState: MutableState<Boolean> = mutableStateOf(false),
) {
    private var transcriptOpen by transcriptOpenState
    var transcriptRunID by runState
        private set
    private var formatName by formatState
    var format: TranscriptFormat
        get() = TranscriptFormat.valueOf(formatName)
        set(value) { formatName = value.name }
    var includeTimes by timesState
    var measurementsOpen by measurementsOpenState
        private set
    var exportID by attemptState
        private set
    var exportText by textState

    fun openTranscript(runID: String) { transcriptRunID = runID; transcriptOpen = true }
    fun closeTranscript() { transcriptOpen = false }
    fun showsTranscript(runID: String?, busy: Boolean) = transcriptOpen && runID == transcriptRunID && !busy
    fun openMeasurements(id: String) { exportID = id; measurementsOpen = true }
    fun closeMeasurements() { measurementsOpen = false }
}

internal class ExportDialogs(
    private val request: ExportRequests,
    private val transcriptPicker: (Intent) -> Unit,
    private val exportPicker: (String) -> Unit,
) {
    fun transcript(runID: String) = request.openTranscript(runID)
    fun measurements(id: String) = request.openMeasurements(id)

    @Composable
    fun Transcript(app: PhaseApp, clip: Clip?, run: Run?, busy: Boolean) {
        if (clip == null || run == null || !request.showsTranscript(run.id, busy)) return
        val exportTitle = recordingTitle(clip)
        val format = request.format
        ExportSheet(app, run, format, request.includeTimes, onFormat = { request.format = it }, onTimes = { request.includeTimes = it }, close = request::closeTranscript,
            save = {
                request.closeTranscript()
                transcriptPicker(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(format.mime).putExtra(Intent.EXTRA_TITLE, app.transcriptName(exportTitle, run.done, format)))
            })
    }

    @Composable
    fun Measurements() {
        fun launch(includeText: Boolean) {
            request.closeMeasurements()
            request.exportText = includeText
            exportPicker("amico-${request.exportID}.json")
        }
        if (request.measurementsOpen) AlertDialog(onDismissRequest = request::closeMeasurements, title = { Text(stringResource(R.string.measurements_save)) },
            text = { Text(stringResource(R.string.measurements_warning)) },
            confirmButton = { TextButton(onClick = { launch(false) }) { Text(stringResource(R.string.metrics_only)) } },
            dismissButton = { TextButton(onClick = { launch(true) }) { Text(stringResource(R.string.metrics_with_text)) } })
    }
}

@Composable
internal fun rememberExportDialogs(app: PhaseApp): ExportDialogs {
    val transcriptOpen = rememberSaveable { mutableStateOf(false) }
    val runID = rememberSaveable { mutableStateOf("") }
    val format = rememberSaveable { mutableStateOf(TranscriptFormat.TXT.name) }
    val includeTimes = rememberSaveable { mutableStateOf(true) }
    val measurementsOpen = rememberSaveable { mutableStateOf(false) }
    val exportID = rememberSaveable { mutableStateOf("") }
    val exportText = rememberSaveable { mutableStateOf(false) }
    val request = remember { ExportRequests(transcriptOpen, runID, format, includeTimes, measurementsOpen, exportID, exportText) }
    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) app.export(request.exportID, uri, request.exportText)
    }
    val transcriptPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) result.data?.data?.let { uri ->
            app.exportTranscript(request.transcriptRunID, uri, request.format, request.includeTimes)
        }
    }
    return remember(request, transcriptPicker, exportPicker) {
        ExportDialogs(request, { transcriptPicker.launch(it) }, { exportPicker.launch(it) })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExportSheet(app: PhaseApp, run: Run, format: TranscriptFormat, includeTimes: Boolean, onFormat: (TranscriptFormat) -> Unit,
                         onTimes: (Boolean) -> Unit, save: () -> Unit, close: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    var working by remember { mutableStateOf(false) }
    var copied by remember(run.id, format, includeTimes) { mutableStateOf(false) }
    var error by remember(format, includeTimes) { mutableStateOf<Int?>(null) }
    fun work(action: suspend () -> Unit) {
        if (working) return
        working = true
        app.main.launch { try { action() } finally { working = false } }
    }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = colors.surface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        SheetBars()
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.export_transcript), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            if (!run.done) Text(stringResource(R.string.export_partial, notebookTime(run.completedSeconds)), color = colors.tertiary)
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TranscriptFormat.entries.forEach { option ->
                    val (name, detail) = when (option) {
                        TranscriptFormat.TXT -> R.string.format_text to R.string.format_text_detail
                        TranscriptFormat.MARKDOWN -> R.string.format_markdown to R.string.format_markdown_detail
                        TranscriptFormat.SRT -> R.string.format_subtitles to R.string.format_subtitles_detail
                    }
                    Row(Modifier.fillMaxWidth().clip(cardShape).background(colors.surfaceContainerLow)
                        .selectable(selected = format == option, role = Role.RadioButton, onClick = { onFormat(option) }).padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(name), style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(detail), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                        RadioButton(selected = format == option, onClick = null)
                    }
                }
            }
            if (format != TranscriptFormat.SRT) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(value = includeTimes, role = Role.Switch, onValueChange = onTimes), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.include_times), Modifier.weight(1f))
                Switch(checked = includeTimes, onCheckedChange = null)
            }
            error?.let { Text(stringResource(it), color = colors.error) }
            Text(stringResource(R.string.export_privacy), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val button = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                Button(enabled = !working, modifier = button, colors = cobaltButton(), onClick = { work {
                    val intent = app.shareTranscript(run.id, format, includeTimes)
                    if (intent != null && runCatching { context.startActivity(intent) }.isSuccess) close() else error = R.string.share_failed
                } }) { Text(stringResource(R.string.share)) }
                FilledTonalButton(enabled = !working, modifier = button, onClick = save) { Text(stringResource(R.string.save_file)) }
                FilledTonalButton(enabled = !working, modifier = button, onClick = { work {
                    if (app.copyTranscript(run.id, includeTimes && format != TranscriptFormat.SRT)) { copied = true; error = null } else error = R.string.copy_failed
                } }) { Text(stringResource(if (copied) R.string.text_copied else R.string.copy_text)) }
            }
        }
    }
}
