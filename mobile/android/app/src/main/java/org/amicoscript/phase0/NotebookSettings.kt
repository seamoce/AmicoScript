package org.amicoscript.phase0

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.net.toUri
import androidx.annotation.StringRes
import androidx.core.view.WindowCompat
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import java.text.NumberFormat

internal enum class Appearance(@get:StringRes val title: Int) {
    System(R.string.appearance_system), Light(R.string.appearance_light), Dark(R.string.appearance_dark);

    companion object {
        fun read(saved: String?) = entries.firstOrNull { it.name == saved } ?: System
    }
}

internal enum class SettingsPage(@get:StringRes val title: Int) {
    Home(R.string.settings), Welcome(R.string.welcome), Guide(R.string.guide), About(R.string.about), Licenses(R.string.licenses),
    License(R.string.licenses), Diagnostics(R.string.diagnostics), VoiceProfiles(R.string.identity_profiles), Backup(R.string.backup_title),
    LineTap(R.string.line_tap)
}

@get:StringRes internal val LineTap.title: Int
    get() = when (this) {
        LineTap.Continue -> R.string.line_tap_continue
        LineTap.OnlyLine -> R.string.line_tap_only_line
        LineTap.MoveOnly -> R.string.line_tap_move_only
    }

@get:StringRes private val LineTap.detail: Int
    get() = when (this) {
        LineTap.Continue -> R.string.line_tap_continue_detail
        LineTap.OnlyLine -> R.string.line_tap_only_line_detail
        LineTap.MoveOnly -> R.string.line_tap_move_only_detail
    }

@Composable
internal fun NotebookSettings(appearance: Appearance, choose: (Appearance) -> Unit, lineTap: LineTap, go: (SettingsPage) -> Unit,
                              transcribeNow: Boolean, changeTranscribeNow: (Boolean) -> Unit, models: () -> Unit, notifications: () -> Unit,
                              scroll: ScrollState, transcribeHelp: () -> Unit,
                              /** While one is being saved or restored. */ backup: StateFlow<BackupProgress?>? = null) {
    SettingsColumn(scroll = scroll) {
        SettingsGroup(stringResource(R.string.appearance)) {
            Column(Modifier.selectableGroup()) {
                Appearance.entries.forEachIndexed { index, option ->
                    if (index > 0) SettingsRule()
                    Row(Modifier.fillMaxWidth().selectable(appearance == option, role = Role.RadioButton) { choose(option) }
                        .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        RadioButton(selected = appearance == option, onClick = null)
                        Text(stringResource(option.title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
        SettingsGroup(stringResource(R.string.listening)) {
            SettingsLink(stringResource(R.string.line_tap), { go(SettingsPage.LineTap) }, detail = stringResource(lineTap.title))
        }
        SettingsGroup(stringResource(R.string.transcription_settings)) {
            SettingsLink(stringResource(R.string.models), models)
            SettingsRule()
            SettingsSwitch(stringResource(R.string.transcribe_now), stringResource(R.string.transcribe_now_detail), transcribeNow, changeTranscribeNow, help = transcribeHelp)
            SettingsRule()
            SettingsLink(stringResource(R.string.notification_controls), notifications)
            if (BuildConfig.VOICE_IDENTITY_PROTOTYPE) {
                SettingsRule()
                SettingsLink(stringResource(R.string.identity_profiles), { go(SettingsPage.VoiceProfiles) })
            }
        }
        SettingsGroup(stringResource(R.string.app_name)) {
            if (Build.VERSION.SDK_INT >= 33) {
                val context = LocalContext.current
                SettingsLink(stringResource(R.string.language), { openAppLanguage(context) },
                    detail = stringResource(R.string.language_name))
                SettingsRule()
            }
            val saved = backup?.collectAsStateWithLifecycle()?.value?.fraction
            val locale = LocalConfiguration.current.locales[0]
            SettingsLink(stringResource(R.string.backup_title), { go(SettingsPage.Backup) }, detail = saved?.let { NumberFormat.getPercentInstance(locale).format(it) })
            SettingsRule()
            SettingsLink(stringResource(R.string.welcome), { go(SettingsPage.Welcome) })
            SettingsRule()
            SettingsLink(stringResource(R.string.guide), { go(SettingsPage.Guide) })
            SettingsRule()
            SettingsLink(stringResource(R.string.about), { go(SettingsPage.About) })
        }
    }
}

@Composable
internal fun NotebookLineTap(lineTap: LineTap, choose: (LineTap) -> Unit, help: () -> Unit) {
    SettingsColumn {
        SettingsGroup(stringResource(R.string.line_tap_heading)) {
            Column(Modifier.selectableGroup()) {
                LineTap.entries.forEachIndexed { index, option ->
                    if (index > 0) SettingsRule()
                    Row(Modifier.fillMaxWidth().selectable(lineTap == option, role = Role.RadioButton) { choose(option) }
                        .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        RadioButton(selected = lineTap == option, onClick = null)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(stringResource(option.title), style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(option.detail), style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        SettingsHelp(help)
    }
}

@Composable
private fun SettingsHelp(open: () -> Unit, style: TextStyle = MaterialTheme.typography.labelLarge) {
    TextButton(onClick = open, modifier = Modifier.padding(start = 4.dp).heightIn(min = 48.dp), shape = rowShape) {
        Text(stringResource(R.string.settings_how_it_works), style = style)
    }
}

/** Android's per-app language screen, falling back to the app's system details screen when the phone has none. */
private fun openAppLanguage(context: Context) {
    val pkg = "package:${context.packageName}".toUri()
    runCatching { context.startActivity(Intent(Settings.ACTION_APP_LOCALE_SETTINGS, pkg)) }
        .onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)) } }
}

private const val PROJECT = "https://github.com/seamoce/AmicoScript"
private const val WEBSITE = "https://seamoce.github.io/AmicoScript/"
private const val AUTHOR = "https://sim1.org"
private const val KO_FI = "https://ko-fi.com/seamoce"

@Composable
internal fun NotebookAbout(models: List<Model>, licenses: () -> Unit, diagnostics: () -> Unit, report: () -> Unit, linkFailed: () -> Unit) {
    val context = LocalContext.current
    val info = remember(context) { context.packageManager.getPackageInfo(context.packageName, 0) }
    val colors = MaterialTheme.colorScheme
    var whyFree by rememberSaveable { mutableStateOf(false) }
    if (whyFree) AlertDialog(onDismissRequest = { whyFree = false },
        // Large text scrolls, so the button stays in reach.
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for (line in listOf(R.string.why_free, R.string.why_free_coffee)) Text(stringResource(line), color = colors.onSurface, style = MaterialTheme.typography.bodyMedium)
        } },
        confirmButton = { TextButton(onClick = { whyFree = false }) { Text(stringResource(R.string.close)) } })
    SettingsColumn {
        Card(Modifier.fillMaxWidth(), shape = cardShape, colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLow)) {
            Column {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        TappableMark(colors.primary, Modifier.size(48.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(stringResource(R.string.app_name), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                            Text(stringResource(R.string.version_build, info.versionName.orEmpty(), info.longVersionCode),
                                style = MaterialTheme.typography.bodySmall, fontFamily = plexMono, color = colors.onSurfaceVariant)
                        }
                    }
                    Text(stringResource(R.string.about_tagline), style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(R.string.about_detail), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
                SettingsRule()
                AuthorRow { openExternal(context, AUTHOR, linkFailed) }
            }
        }
        SettingsGroup(stringResource(R.string.support_project)) {
            SettingsLink(stringResource(R.string.star_on_github), { openExternal(context, PROJECT, linkFailed) },
                external = true, leading = Glyph.Star)
            SettingsRule()
            SettingsLink(stringResource(R.string.buy_me_a_coffee), { openExternal(context, KO_FI, linkFailed) },
                external = true, leading = Glyph.Coffee, subtitle = stringResource(R.string.ko_fi),
                info = R.string.why_free_title) { whyFree = true }
        }
        SettingsGroup(stringResource(R.string.about_help)) {
            SettingsLink(stringResource(R.string.diagnostics), diagnostics)
            SettingsRule()
            SettingsLink(stringResource(R.string.report_issue), report, external = true)
        }
        SettingsGroup(stringResource(R.string.project)) {
            ExternalLink(stringResource(R.string.website), WEBSITE, linkFailed)
            SettingsRule()
            ExternalLink(stringResource(R.string.privacy_policy), "${WEBSITE}privacy-android.html", linkFailed)
            SettingsRule()
            ExternalLink(stringResource(R.string.documentation), "${WEBSITE}docs.html", linkFailed)
            SettingsRule()
            ExternalLink(stringResource(R.string.source_code), PROJECT, linkFailed)
            SettingsRule()
            ExternalLink(stringResource(R.string.benchmarks), "$PROJECT/blob/main/BENCHMARKS.md", linkFailed)
            SettingsRule()
            ExternalLink(stringResource(R.string.community), "https://t.me/amicoscript", linkFailed)
        }
        SettingsGroup(stringResource(R.string.transcription_models)) {
            models.filterNot(Model::speakers).forEachIndexed { index, model ->
                if (index > 0) SettingsRule()
                ExternalLink(model.label, model.sourcePage, linkFailed)
            }
            if (models.isNotEmpty()) SettingsRule()
            ExternalLink("OpenAI Whisper", "https://github.com/openai/whisper", linkFailed)
            SettingsRule()
            ExternalLink("NVIDIA Parakeet", "https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3", linkFailed)
            SettingsRule()
            ExternalLink("Cohere Transcribe 2 Nano", "https://huggingface.co/CohereLabs/cohere-transcribe-2.0-nano", linkFailed)
            SettingsRule()
            ExternalLink("TinyASR", "https://github.com/dkaraush/tinyasr", linkFailed)
        }
        models.firstOrNull(Model::speakers)?.let { model ->
            SettingsGroup(stringResource(R.string.speaker_model)) {
                ExternalLink("pyannote segmentation 3.0", model.sourcePage, linkFailed)
                SettingsRule()
                ExternalLink("WeSpeaker CAM++ (LM)", "https://huggingface.co/Wespeaker/wespeaker-voxceleb-campplus-LM", linkFailed)
            }
        }
        SettingsGroup(stringResource(R.string.acknowledgments)) {
            ExternalLink("whisper.cpp", "https://github.com/ggml-org/whisper.cpp", linkFailed)
            SettingsRule()
            ExternalLink("sherpa-onnx", "https://github.com/k2-fsa/sherpa-onnx", linkFailed)
            SettingsRule()
            ExternalLink("ONNX Runtime", "https://github.com/microsoft/onnxruntime", linkFailed)
            SettingsRule()
            ExternalLink("IBM Plex", "https://github.com/IBM/plex", linkFailed)
            SettingsRule()
            SettingsLink(stringResource(R.string.licenses), licenses)
        }
    }
}

internal enum class License(val file: String, val component: String = "", @get:StringRes val title: Int = 0) {
    Project("AmicoScript-LICENSE.txt", "AmicoScript"),
    Whisper("whisper-cpp-LICENSE.txt", "whisper.cpp"),
    WhisperWeights("whisper-weights-LICENSE.txt", title = R.string.whisper_weights),
    Tiny("tinyasr-LICENSE.txt", "TinyASR"),
    Sherpa("sherpa-onnx-LICENSE.txt", "sherpa-onnx"),
    Onnx("onnxruntime-LICENSE.txt", "ONNX Runtime"),
    OnnxNotices("onnxruntime-ThirdPartyNotices.txt", title = R.string.onnx_notices),
    Sans("IBMPlexSans-OFL.txt", "IBM Plex Sans"),
    Mono("IBMPlexMono-OFL.txt", "IBM Plex Mono"),
    Symbols("MaterialSymbols-LICENSE.txt", "Material Symbols"),
    Parakeet("CC-BY-4.0.txt", "Parakeet · CC BY 4.0"),
    Models("MODEL-NOTICES.txt", title = R.string.model_notices),
    Segmentation("speaker-segmentation-LICENSE.txt", "pyannote segmentation 3.0 · MIT"),
    LiteRtLm("LiteRT-LM-LICENSE.txt", "LiteRT-LM"),
    LiteRtLmNotices("LiteRT-LM-THIRD_PARTY_NOTICE.txt", title = R.string.litert_lm_notices),
    LiteRt("LiteRT-LICENSE.txt", "LiteRT"),
    LiteRtNotices("LiteRT-THIRD_PARTY_NOTICE.txt", title = R.string.litert_notices),
    PlayUpdate("Google-Play-LICENSE.txt", title = R.string.play_update_licence);

    @Composable fun label() = if (title == 0) component else stringResource(title)
}

@Composable
internal fun NotebookLicenses(open: (License) -> Unit) {
    SettingsColumn {
        SettingsGroup(stringResource(R.string.licenses)) {
            License.entries.forEachIndexed { index, item ->
                if (index > 0) SettingsRule()
                SettingsLink(item.label(), { open(item) })
            }
        }
    }
}

/** Most loads finish before a spinner would help; show one only when they don't. */
@Composable
internal fun SlowLoading() {
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(400); slow = true }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { if (slow) CircularProgressIndicator() }
}

@Composable
internal fun NotebookLicense(item: License) {
    val assets = LocalContext.current.assets
    val unavailable = stringResource(R.string.license_unavailable)
    val blocks by produceState<List<String>?>(null, item, unavailable) {
        value = withContext(Dispatchers.IO) {
            val license = runCatching { assets.open(item.file).bufferedReader().useLines { lines ->
                lines.chunked(40).map { it.joinToString("\n") }.toList()
            } }.getOrElse { listOf(unavailable) }
            // These excerpts ship with the project. Read the credits from the same data as the recording.
            license + if (item != License.Project) emptyList() else runCatching {
                val manifest = assets.open(EXAMPLE_MANIFEST).bufferedReader().use { it.readText() }
                ExampleAsset.read(manifest).values.map { asset ->
                    val credit = asset.credit
                    listOfNotNull(asset.title, credit.author, credit.source, credit.license, credit.licenseLink, credit.notice)
                        .joinToString("\n")
                }
            }.getOrElse { emptyList() }
        }
    }
    val text = blocks
    if (text == null) SlowLoading()
    else SelectionContainer {
        LazyColumn(contentPadding = PaddingValues(16.dp)) {
            items(text) { block -> Text(block, fontFamily = plexMono, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

@Composable
internal fun SettingsColumn(modifier: Modifier = Modifier, scroll: ScrollState = rememberScrollState(), content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxSize().verticalScroll(scroll).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp), content = content)
}

@Composable
internal fun SettingsGroup(title: String, detail: String? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, Modifier.weight(1f).alignByBaseline().semantics { heading() }, style = MaterialTheme.typography.titleSmall, color = colors.onSurfaceVariant)
            if (detail != null) Text(detail, Modifier.alignByBaseline(), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        Card(Modifier.fillMaxWidth(), shape = cardShape, colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLow), content = content)
    }
}

@Composable
internal fun SettingsRule() = HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)

/** [info] names the small i after the title, which does [explain] and not [open]. */
@Composable
private fun SettingsLink(title: String, open: () -> Unit, external: Boolean = false, detail: String? = null,
                         leading: Glyph? = null, subtitle: String? = null, @StringRes info: Int? = null, explain: () -> Unit = { }) {
    val actionLabel = if (external) stringResource(R.string.opens_link) else null
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = actionLabel, onClick = open)
        .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (leading != null) CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.primary) {
            NotebookIcon(leading, Modifier.size(24.dp))
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium)
                // 48 dp to touch, but only 20 dp of the line.
                if (info != null) Box(Modifier.padding(start = 8.dp).size(20.dp).wrapContentSize(unbounded = true)) {
                    IconButton(explain, Modifier.size(48.dp)) { Icon(glyphPainter(Glyph.Info), stringResource(info), Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        NotebookIcon(if (external) Glyph.External else Glyph.Chevron, Modifier.size(20.dp))
    }
}

private fun openExternal(context: Context, url: String, failed: () -> Unit) {
    if (!runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }.isSuccess) failed()
}

/** Only the drawing: the row around it is the one switch to tap. The check repeats that it is on, and the grey edge is readable when it is off. */
@Composable
internal fun NotebookSwitch(on: Boolean, enabled: Boolean = true) {
    val colors = MaterialTheme.colorScheme
    Switch(on, onCheckedChange = null, enabled = enabled,
        thumbContent = if (on) ({ NotebookIcon(Glyph.Check, Modifier.size(SwitchDefaults.IconSize)) }) else null,
        colors = SwitchDefaults.colors(uncheckedThumbColor = colors.onSurfaceVariant, uncheckedBorderColor = colors.onSurfaceVariant,
            disabledUncheckedBorderColor = colors.onSurfaceVariant.copy(alpha = .38f)))
}

/** [help] sits close under the detail, in the same size, so it reads as part of this row and not as the next one. */
@Composable
private fun SettingsSwitch(title: String, detail: String, on: Boolean, change: (Boolean) -> Unit, help: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = change).heightIn(min = 56.dp)
        .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = if (help == null) 12.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        NotebookSwitch(on)
    }
    if (help != null) SettingsHelp(help, MaterialTheme.typography.titleSmall)
}

@Composable
internal fun ExternalLink(title: String, url: String, failed: () -> Unit) {
    val context = LocalContext.current
    SettingsLink(title, { openExternal(context, url, failed) }, external = true)
}

/** The author's row at the bottom of the app card. */
@Composable
private fun AuthorRow(open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = stringResource(R.string.opens_link), onClick = open)
        .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(Color.White).border(1.dp, colors.outlineVariant, CircleShape)) {
            Image(painterResource(R.drawable.author_seamoce), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.made_by), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.author_site), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        NotebookIcon(Glyph.External, Modifier.size(20.dp))
    }
}

/** A sheet has its own window, which follows the phone's theme. Its system bars must follow the app's. */
@Composable
internal fun SheetBars(blueTop: Boolean = false) {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    val dark = MaterialTheme.colorScheme.surface.luminance() < .5f
    SideEffect {
        window.isNavigationBarContrastEnforced = false
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark && !blueTop
            isAppearanceLightNavigationBars = !dark
        }
    }
}
