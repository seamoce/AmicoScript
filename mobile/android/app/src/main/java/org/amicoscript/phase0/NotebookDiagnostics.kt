package org.amicoscript.phase0

import android.os.PowerManager
import android.os.SystemClock
import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.NumberFormat

internal enum class SessionEvent(val key: String) {
    Opened("app_visible"), Hidden("app_hidden"), PlaybackStarted("playback_started"),
    PlaybackPaused("playback_paused"), PlaybackFailed("playback_failed")
}

/** Fixed vocabulary only, with relative times. Never accepts filenames, text, identifiers or raw errors. */
internal class SessionDiagnostics {
    private val began = SystemClock.elapsedRealtime()
    private val events = ArrayDeque<Pair<SessionEvent, Long>>()

    @Synchronized fun note(event: SessionEvent) {
        if (events.size == 128) events.removeFirst()
        events.addLast(event to (SystemClock.elapsedRealtime() - began))
    }

    @Synchronized fun snapshot(): JSONArray = JSONArray(events.map { (event, time) ->
        JSONObject().put("event", event.key).put("elapsedMs", time)
    })
}

private data class Measurement(val run: Run?, val model: String, val setup: JSONObject?, val attempt: JSONObject?)

@Composable
internal fun NotebookDiagnostics(app: PhaseApp, runId: String?, choice: String, revision: Int, enabled: Boolean,
                                 timings: Boolean, changeTimings: (Boolean) -> Unit, export: (String) -> Unit,
                                 session: () -> Unit) {
    val data by produceState<Measurement?>(null, runId, choice, revision) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val run = if (runId == null) app.journal.latestTranscriptionRun() else app.journal.run(runId)?.takeUnless(Run::isExample)
                val attempts = run?.let { app.journal.attempts(it.id) }.orEmpty()
                val model = app.models.items.firstOrNull { it.id == (run?.model ?: choice) }
                val setup = attempts.firstOrNull()?.optJSONObject("modelPreparation")
                    ?: model?.takeIf { run == null || it.revision == run.revision }?.let(app.models::receipt)
                Measurement(run, model?.label.orEmpty(), setup, attempts.lastOrNull())
            }.getOrElse { Measurement(null, "", null, null) }
        }
    }
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val number = remember(locale) { NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 3 } }
    fun JSONObject?.measure(key: String) = this?.optDouble(key)?.takeIf(Double::isFinite)
    fun JSONObject?.count(key: String) = this?.optLong(key, -1)?.takeIf { it >= 0 }
    val run = data?.run
    val attempt = data?.attempt
    val setup = data?.setup
    val health = attempt?.optJSONObject("health")
    val thermal = health.count("thermalHighest")?.let { thermalLabel(it.toInt()) }
    val batteryStart = health?.optJSONObject("initialBattery").count("percent")
    val batteryEnd = health?.optJSONObject("finalBattery").count("percent")
    val unavailable = stringResource(R.string.unavailable)
    val rtf = run?.takeIf { it.completedSeconds > 0 }?.let { it.processingSeconds / it.completedSeconds }
    SettingsColumn {
        Text(stringResource(if (runId != null) R.string.diagnostics_current else R.string.diagnostics_latest), color = MaterialTheme.colorScheme.onSurfaceVariant)
        SettingsGroup(stringResource(R.string.measurements)) {
            @Composable fun seconds(value: Double?) = value?.let { stringResource(R.string.seconds_value, number.format(it)) }
            val rows = listOf(
                R.string.model_label to data?.model?.ifBlank { null },
                R.string.spoken_language to run?.let { spokenLanguageLabel(it.requestedLanguage) },
                R.string.audio_length to run?.let { notebookTime(it.duration) },
                R.string.download_time to seconds(setup.measure("downloadAndVerifySeconds")),
                R.string.pack_copy_time to seconds(setup.measure("verifiedCopySeconds")),
                R.string.first_load to seconds(setup.measure("firstLoadAndProbeSeconds")),
                R.string.warm_load to seconds(attempt.measure("loadSeconds")),
                R.string.processing_time to seconds(run?.takeIf { it.cursor > 0 }?.processingSeconds),
                R.string.real_time_factor to rtf?.let { "${number.format(it)}×" },
                R.string.wall_time to seconds(attempt.measure("wallSeconds")),
                R.string.peak_memory to health.count("peakRssBytes")?.let { Formatter.formatFileSize(context, it) },
                R.string.highest_thermal to thermal?.let { stringResource(it) },
                R.string.battery to if (batteryStart != null && batteryEnd != null) stringResource(R.string.battery_change, batteryStart, batteryEnd) else null
            )
            rows.forEachIndexed { index, (label, value) ->
                if (index > 0) SettingsRule()
                ListItem(headlineContent = { Text(stringResource(label)) }, supportingContent = { Text(value ?: if (data == null) "" else unavailable) },
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow))
            }
        }
        SettingsGroup(stringResource(R.string.diagnostic_exports)) {
            ListItem(modifier = Modifier.toggleable(timings, enabled = enabled, role = Role.Switch, onValueChange = changeTimings),
                headlineContent = { Text(stringResource(R.string.word_timings)) },
                supportingContent = { Text(stringResource(R.string.word_timing_exports)) },
                trailingContent = { Switch(timings, onCheckedChange = null, enabled = enabled) },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow))
            SettingsRule()
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { run?.let { export(it.id) } }, enabled = enabled && attempt != null && run != null, modifier = Modifier.heightIn(min = 48.dp), colors = cobaltButton()) {
                    Text(stringResource(R.string.export_measurements))
                }
                Text(stringResource(R.string.measurements_privacy), color = MaterialTheme.colorScheme.onSurfaceVariant)
                FilledTonalButton(onClick = session, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.share_session)) }
                Text(stringResource(R.string.session_privacy), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@StringRes private fun thermalLabel(level: Int): Int? = when (level) {
    PowerManager.THERMAL_STATUS_NONE -> R.string.thermal_none
    PowerManager.THERMAL_STATUS_LIGHT -> R.string.thermal_light
    PowerManager.THERMAL_STATUS_MODERATE -> R.string.thermal_moderate
    PowerManager.THERMAL_STATUS_SEVERE -> R.string.thermal_severe
    PowerManager.THERMAL_STATUS_CRITICAL -> R.string.thermal_critical
    PowerManager.THERMAL_STATUS_EMERGENCY -> R.string.thermal_emergency
    PowerManager.THERMAL_STATUS_SHUTDOWN -> R.string.thermal_shutdown
    else -> null
}
