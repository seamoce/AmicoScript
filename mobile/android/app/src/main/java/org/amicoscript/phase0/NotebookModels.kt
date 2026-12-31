package org.amicoscript.phase0

import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun NotebookModels(models: List<Model>, packs: Map<String, PackStorage>, paces: Map<String, TranscriptionPace>, free: Long?, enabled: Boolean, chosen: String,
                            recommended: String?, download: (Model) -> Unit, install: (Model) -> Unit, select: (Model) -> Unit, remove: (Model) -> Unit,
                            later: (() -> Unit)?, readerModel: (@Composable () -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val (speakers, transcribers) = models.partition(Model::speakers)
    val (installed, missing) = transcribers.partition { packs[it.id]?.ready == true }
    val firstDownload = installed.isEmpty()
    // Whisper Base is only where to start: with a model already here, it is no longer advice.
    val highlighted = missing.firstOrNull { it.id == recommended && (firstDownload || it.guide == ModelGuide.Parakeet) }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        if (firstDownload) item(key = "choice") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.models_first_choice), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(R.string.models_download_hint), color = colors.onSurfaceVariant)
                later?.let { TextButton(onClick = it) { Text(stringResource(R.string.later)) } }
            }
        }
        if (installed.isNotEmpty()) item(key = "installed") {
            SettingsGroup(stringResource(R.string.models_on_phone)) {
                Column(Modifier.selectableGroup()) {
                    installed.forEachIndexed { index, model ->
                        if (index > 0) SettingsRule()
                        InstalledModel(model, packs[model.id]?.bytes ?: model.bytes, model.id == chosen, enabled, { select(model) }) { remove(model) }
                    }
                }
            }
        }
        if (missing.isNotEmpty()) item(key = "missing") {
            SettingsGroup(stringResource(R.string.models_to_download), free?.let { stringResource(R.string.models_free, Formatter.formatShortFileSize(context, it)) }) {
                highlighted?.let { RecommendedModel(it, packs[it.id], paces[it.id], enabled, { download(it) }, { install(it) }) { remove(it) } }
                (missing - setOfNotNull(highlighted)).newestFirst(BuildConfig.VERSION_CODE).forEachIndexed { index, model ->
                    if (index > 0) SettingsRule()
                    key(model.id) { MissingModel(model, packs[model.id], paces[model.id], enabled, { download(model) }, { install(model) }) { remove(model) } }
                }
            }
        }
        if (speakers.isNotEmpty() || readerModel != null) item(key = "extra") {
            SettingsGroup(stringResource(R.string.models_extra)) {
                speakers.forEach { model ->
                    val pack = packs[model.id]
                    if (pack?.ready == true) ModelRow(model.rowTitle(), pack.bytes, stringResource(R.string.model_ready), menu = { ModelMenu(enabled, remove = { remove(model) }) })
                    else MissingModel(model, pack, null, enabled, { download(model) }, { install(model) }) { remove(model) }
                }
                if (speakers.isNotEmpty() && readerModel != null) SettingsRule()
                readerModel?.invoke()
            }
        }
    }
}

@Composable
internal fun Model.title() = if (speakers) stringResource(R.string.speaker_model) else displayName

/** Short enough to sit beside the size. */
@Composable
private fun Model.rowTitle() = guide?.shortName ?: title()

@Composable
private fun InstalledModel(model: Model, bytes: Long, chosen: Boolean, enabled: Boolean, select: () -> Unit, remove: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).selectable(chosen, enabled = enabled, role = Role.RadioButton, onClick = select)
            .heightIn(min = 64.dp).padding(start = 16.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RadioButton(selected = chosen, onClick = null, enabled = enabled)
            ModelSummary(model.rowTitle(), bytes, model.guide?.let { stringResource(it.brief) }, Modifier.weight(1f))
        }
        ModelMenu(enabled, remove = remove)
    }
}

/** The one suggested model, always open. */
@Composable
private fun RecommendedModel(model: Model, pack: PackStorage?, pace: TranscriptionPace?, enabled: Boolean, download: () -> Unit, install: () -> Unit, remove: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val parakeet = model.guide == ModelGuide.Parakeet
    Column(Modifier.fillMaxWidth().background(colors.primaryContainer).padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(if (parakeet) R.string.guide_recommended_phone else R.string.guide_start), style = MaterialTheme.typography.titleSmall, color = colors.primary)
            ModelSummary(model.rowTitle(), model.bytes, packStatus(pack))
        }
        ModelDetails(enabled, download, primary = true, menu = { ModelMenu(enabled, install = install, remove = remove.takeIf { pack?.hasFiles == true }) }) {
            // Suggested only where memory is plenty, so without the warning for 4 GB phones.
            GuideText(model, pace, if (parakeet) R.string.guide_parakeet_limit_roomy else null)
        }
    }
}

@Composable
internal fun MissingModel(model: Model, pack: PackStorage?, pace: TranscriptionPace?, enabled: Boolean, download: () -> Unit, install: () -> Unit, remove: () -> Unit) {
    val stored = pack?.hasFiles == true
    ModelRow(model.rowTitle(), model.bytes, packStatus(pack) ?: stringResource(model.guide?.brief ?: R.string.speaker_brief), startOpen = stored,
        new = model.isNew(BuildConfig.VERSION_CODE)) {
        ModelDetails(enabled, download, menu = { ModelMenu(enabled, install = install, remove = remove.takeIf { stored }) }) { GuideText(model, pace) }
    }
}

/** What is left on the phone of a model that cannot be used. */
@Composable
private fun packStatus(pack: PackStorage?) = pack?.takeIf { it.hasFiles }?.let {
    stringResource(R.string.model_with_size, stringResource(if (it.removalPending) R.string.model_removal_pending else R.string.model_needs_install),
        stringResource(R.string.model_storage_size, Formatter.formatShortFileSize(LocalContext.current, it.bytes)))
}

@Composable
private fun GuideText(model: Model, pace: TranscriptionPace?, @StringRes limit: Int? = null) {
    val colors = MaterialTheme.colorScheme
    val guide = model.guide
    if (guide == null) return Text(stringResource(R.string.speaker_optional), style = MaterialTheme.typography.bodyMedium)
    val measured = pace?.estimate(60.0)
    Text(stringResource(guide.detail), style = MaterialTheme.typography.bodyMedium)
    Text(stringResource(limit ?: guide.detailLimit), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    Text(if (measured == null) stringResource(guide.time) else stringResource(R.string.guide_time_here, notebookTime(measured)),
        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    guide.detailNote?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
}

/** One model in two lines. With [details] a tap opens it in place; the rows above never move. */
@Composable
internal fun ModelRow(title: String, bytes: Long?, brief: String, startOpen: Boolean = false, new: Boolean = false, menu: (@Composable () -> Unit)? = null,
    details: (@Composable () -> Unit)? = null) {
    var choice by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val open = choice ?: startOpen
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().then(if (details == null) Modifier else Modifier.clickable(role = Role.Button,
            onClickLabel = stringResource(if (open) R.string.model_hide_details else R.string.model_show_details)) { choice = !open })
            .heightIn(min = 64.dp).padding(start = 16.dp, end = if (menu == null) 16.dp else 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (menu == null) 12.dp else 0.dp)) {
            ModelSummary(title, bytes, brief, Modifier.weight(1f), new)
            menu?.invoke()
            if (details != null) CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) {
                NotebookIcon(if (open) Glyph.Up else Glyph.Down, Modifier.size(20.dp))
            }
        }
        if (details != null) AnimatedVisibility(open, enter = expandVertically(tween(200), Alignment.Top) + fadeIn(tween(200)),
            exit = shrinkVertically(tween(200), Alignment.Top) + fadeOut(tween(200))) { details() }
    }
}

@Composable
private fun ModelSummary(title: String, bytes: Long?, brief: String?, modifier: Modifier = Modifier, new: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Column(modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // Wraps under the name when large text leaves no room beside it.
            FlowRow(Modifier.weight(1f).alignByBaseline(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, Modifier.alignByBaseline(), style = MaterialTheme.typography.titleMedium)
                if (new) Text(stringResource(R.string.model_new), Modifier.alignByBaseline(), style = MaterialTheme.typography.titleSmall, color = colors.primary)
            }
            if (bytes != null) Text(Formatter.formatShortFileSize(LocalContext.current, bytes), Modifier.alignByBaseline(), fontFamily = plexMono,
                fontWeight = FontWeight.Medium, fontSize = 14.sp, color = colors.onSurfaceVariant)
        }
        if (brief != null) Text(brief, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }
}

/** The text of an open row, then Download and the actions rarely needed. */
@Composable
internal fun ModelDetails(enabled: Boolean, download: () -> Unit, primary: Boolean = false, menu: @Composable () -> Unit, text: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = text)
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            if (primary) Button(onClick = download, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp), colors = cobaltButton()) { Text(stringResource(R.string.model_download)) }
            else FilledTonalButton(onClick = download, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.model_download)) }
            menu()
        }
    }
}

/** The actions rarely needed: installing from a file and removing. */
@Composable
internal fun ModelMenu(enabled: Boolean, @StringRes installLabel: Int = R.string.model_install, install: (() -> Unit)? = null, source: (() -> Unit)? = null, remove: (() -> Unit)? = null) {
    var open by remember { mutableStateOf(false) }
    Box {
        NotebookIconButton(Glyph.More, R.string.more, enabled) { open = true }
        NotebookMenu(expanded = open, onDismissRequest = { open = false }) {
            install?.let { NotebookMenuItem(stringResource(installLabel)) { open = false; it() } }
            source?.let { NotebookMenuItem(stringResource(R.string.reader_model_source)) { open = false; it() } }
            remove?.let {
                NotebookMenuItem(stringResource(R.string.model_remove), color = MaterialTheme.colorScheme.error) { open = false; it() }
            }
        }
    }
}

@Composable
internal fun ModelPreparationScreen(model: Model, state: Preparation, palette: ReadingPalette, cancel: () -> Unit, retry: () -> Unit, later: () -> Unit, mobileData: () -> Unit,
                                    active: Boolean = true, voicesOf: String? = null) {
    val scene = remember(model.id) { Introduction(if (state is Preparation.Ready) Step.Ready else Step.Download) }
    LaunchedEffect(scene) { scene.run() }
    LaunchedEffect(scene, state) {
        when (state) {
            is Preparation.Working -> scene.downloaded(state.fractionOf(model))
            is Preparation.Ready -> scene.modelReady()
            is Preparation.Failed -> Unit
        }
    }
    Onboarding(scene, palette, revisit = false, model, state, downloadable = false,
        record = { null }, download = retry, cancel = cancel, dismiss = later, others = { }, leave = later, preparationOnly = true, active = active, mobileData = mobileData, voicesOf = voicesOf)
}
