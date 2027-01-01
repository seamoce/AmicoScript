package org.amicoscript.phase0

import android.content.SharedPreferences
import androidx.annotation.StringRes
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.core.content.edit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

internal enum class GuideTopic(@get:StringRes val title: Int) {
    Read(R.string.guide_read), Write(R.string.guide_write), Tidy(R.string.guide_tidy), Help(R.string.guide_help)
}

/** What the finger does in the light. */
internal enum class TipGesture { Tap, Hold, Swipe, Drag, Pinch }

/**
 * Every entry of the guide, once. The guide page, what's new and the tips that show by themselves all read it from here.
 * A [done] sentence identifies a guide example. A [gesture] can also belong to a tip that only shows in the app.
 * [release] is the version that brought it, null for what was there before the notes. Only entries with a [topic] are in "What you can do".
 */
internal enum class Tip(val glyph: Glyph, @get:StringRes val title: Int, @get:StringRes val detail: Int, val release: Int? = null,
                        val topic: GuideTopic? = null, val gesture: TipGesture? = null, @get:StringRes val done: Int? = null) {
    Listen(Glyph.Play, R.string.tip_listen_title, R.string.tip_listen_detail, null, GuideTopic.Read, TipGesture.Tap, R.string.tip_listen_done),
    Swipe(Glyph.Edit, R.string.whats_new_26_swipe, R.string.whats_new_26_swipe_detail, 26, GuideTopic.Read, TipGesture.Swipe, R.string.tip_swipe_done),
    Full(Glyph.Text, R.string.whats_new_24_full, R.string.whats_new_24_full_detail, 24, GuideTopic.Read, TipGesture.Tap, R.string.tip_full_done),
    Minutes(Glyph.List, R.string.whats_new_26_minutes, R.string.whats_new_26_minutes_detail, 26, GuideTopic.Read, TipGesture.Drag, R.string.tip_minutes_done),
    Pinch(Glyph.Pinch, R.string.tip_pinch_title, R.string.tip_pinch_detail, 26, GuideTopic.Read, TipGesture.Pinch, R.string.tip_pinch_done),
    SummaryKinds(Glyph.Text, R.string.whats_new_31_summary, R.string.whats_new_31_summary_detail, 31, GuideTopic.Read),
    TranscribeNow(Glyph.Wave, R.string.transcribe_now, R.string.guide_transcribe_now_detail, topic = GuideTopic.Write),
    Models(Glyph.Wave, R.string.whats_new_23_models, R.string.whats_new_23_models_detail, 23, GuideTopic.Write),
    OtherModel(Glyph.Wave, R.string.whats_new_24_model, R.string.whats_new_24_model_detail, 24, GuideTopic.Write),
    Versions(Glyph.Text, R.string.tip_versions_title, R.string.tip_versions_detail, null, GuideTopic.Write),
    Language(Glyph.Text, R.string.whats_new_26_language, R.string.whats_new_26_language_detail, 26, GuideTopic.Write),
    LightModel(Glyph.Wave, R.string.whats_new_30_tiny, R.string.whats_new_30_tiny_detail, 30, GuideTopic.Write),
    Voices(Glyph.Person, R.string.whats_new_29_voices, R.string.whats_new_29_voices_detail, 29, GuideTopic.Write),
    Queue(Glyph.List, R.string.whats_new_31_queue, R.string.whats_new_31_queue_detail, 31, GuideTopic.Write),
    Folders(Glyph.Folder, R.string.tip_folders_title, R.string.tip_folders_detail, null, GuideTopic.Tidy, TipGesture.Tap),
    Tags(Glyph.Tag, R.string.tip_tags_title, R.string.tip_tags_detail, null, GuideTopic.Tidy),
    Import(Glyph.Import, R.string.tip_import_title, R.string.tip_import_detail, null, GuideTopic.Tidy, TipGesture.Tap),
    ImportSteps(Glyph.Import, R.string.whats_new_31_import, R.string.whats_new_31_import_detail, 31, GuideTopic.Tidy),
    Select(Glyph.Check, R.string.whats_new_23_selection, R.string.whats_new_23_selection_detail, 23, GuideTopic.Tidy, TipGesture.Hold, R.string.tip_select_done),
    Backup(Glyph.Folder, R.string.whats_new_30_backup, R.string.whats_new_30_backup_detail, 30, GuideTopic.Tidy),
    Restore(Glyph.Import, R.string.whats_new_30_restore, R.string.whats_new_30_restore_detail, 30, GuideTopic.Tidy),
    Report(Glyph.Edit, R.string.whats_new_27_report, R.string.whats_new_27_report_detail, 27, GuideTopic.Help),
    ReportChoice(Glyph.Lock, R.string.whats_new_27_choice, R.string.whats_new_27_choice_detail, 27, GuideTopic.Help),
    NewChoices(Glyph.Check, R.string.whats_new_31_choices, R.string.whats_new_31_choices_detail, 31),
    OpenSearch(Glyph.Search, R.string.whats_new_33_search, R.string.whats_new_33_search_detail, 33),
    WorkWave(Glyph.Wave, R.string.whats_new_33_wave, R.string.whats_new_33_wave_detail, 33),
    ClearChoices(Glyph.Check, R.string.whats_new_33_choices, R.string.whats_new_33_choices_detail, 33),
    ClearDelete(Glyph.Trash, R.string.whats_new_33_delete, R.string.whats_new_33_delete_detail, 33),
    SettingsHelp(Glyph.Play, R.string.whats_new_32_settings_help, R.string.whats_new_32_settings_help_detail, 32),
    LighterIcons(Glyph.BookmarkOutline, R.string.whats_new_32_icons, R.string.whats_new_32_icons_detail, 32),
    VoiceList(Glyph.Person, R.string.whats_new_32_voice, R.string.whats_new_32_voice_detail, 32),
    SupportProject(Glyph.Star, R.string.support_project, R.string.whats_new_32_support_detail, 32, GuideTopic.Help),
    ThemeWipe(Glyph.Check, R.string.whats_new_30_theme, R.string.whats_new_30_theme_detail, 30),
    MovingGuide(Glyph.Play, R.string.whats_new_29_guide, R.string.whats_new_29_guide_detail, 29),
    RoundActions(Glyph.Check, R.string.whats_new_29_actions, R.string.whats_new_29_actions_detail, 29),
    Guide(Glyph.List, R.string.whats_new_28_guide, R.string.whats_new_28_guide_detail, 28),
    WideText(Glyph.Text, R.string.whats_new_28_text, R.string.whats_new_28_text_detail, 28),
    MinutesInView(Glyph.List, R.string.whats_new_28_minutes, R.string.whats_new_28_minutes_detail, 28),
    WaveFeel(Glyph.Wave, R.string.whats_new_28_wave, R.string.whats_new_28_wave_detail, 28),
    Download(Glyph.Import, R.string.whats_new_25_download, R.string.whats_new_25_download_detail, 25),
    RecordMeanwhile(Glyph.Wave, R.string.whats_new_25_record, R.string.whats_new_25_record_detail, 25),
    Wifi(Glyph.Check, R.string.whats_new_25_wifi, R.string.whats_new_25_wifi_detail, 25),
    BackPreview(Glyph.Back, R.string.whats_new_24_back, R.string.whats_new_24_back_detail, 24),
    CalmPause(Glyph.Pause, R.string.whats_new_23_recorder, R.string.whats_new_23_recorder_detail, 23);

    val preference get() = "tip$name"
    @get:StringRes val guideTitle get() = if (this == Listen) R.string.line_tap else title
    @get:StringRes val guideDetail get() = if (this == Listen) R.string.guide_line_tap_detail else detail

    fun playable(wide: Boolean) = done != null && gestureFits(wide)

    /** Beside the player, in landscape, the transcript has no handle to light. */
    fun gestureFits(wide: Boolean) = !(wide && this == Full)
}

/** One after another, the first time there is a transcript to read. */
internal val firstTranscriptTips = listOf(Tip.Listen, Tip.Swipe, Tip.Full)

internal const val FOLDER_TIP_RECORDINGS = 8
internal const val IMPORT_TIP_RECORDINGS = 3
/** Below this the whole wave is detailed enough. */
internal const val PINCH_TIP_SECONDS = 180.0

/** A recording made here is named by the app. Anything else came from a file, even after a rename. */
internal val Clip.imported get() = fileTitle != null

internal fun folderTipDue(recordings: Int, folders: Int) = folders == 0 && recordings >= FOLDER_TIP_RECORDINGS
internal fun importTipDue(recorded: Int, imported: Boolean) = !imported && recorded >= IMPORT_TIP_RECORDINGS
internal fun pinchTipDue(seconds: Double, transcribed: Boolean) = transcribed && seconds >= PINCH_TIP_SECONDS

/** One at most. [done] holds those already shown or made unnecessary. */
internal fun libraryTip(done: Set<Tip>, recordings: Int, recorded: Int, folders: Int): Tip? = when {
    Tip.Folders !in done && folderTipDue(recordings, folders) -> Tip.Folders
    Tip.Import !in done && importTipDue(recorded, imported = recorded < recordings) -> Tip.Import
    else -> null
}

/** Those for the first transcript come together. Any other tip comes alone, on a later visit. */
internal fun readerTips(done: Set<Tip>, seconds: Double, transcribed: Boolean, wide: Boolean): List<Tip> = when {
    !transcribed -> emptyList()
    Tip.Listen !in done -> firstTranscriptTips.filter { it !in done && it.gestureFits(wide) }
    Tip.Pinch !in done && pinchTipDue(seconds, transcribed = true) -> listOf(Tip.Pinch)
    else -> emptyList()
}

/** Never during the introduction or any work, and never beside another notice or question. */
internal fun tipsAllowed(introducing: Boolean, working: Boolean, interrupted: Boolean) =
    !introducing && !working && !interrupted

/** A tip covers the screen, so it waits: for the launch screen, a dialog or menu, a notice, and everything that moves. */
internal fun tipsCalm(focused: Boolean, started: Boolean, still: Boolean, notice: Boolean) = focused && started && still && !notice

/** What the user has already done, so its tip has nothing left to say. */
internal fun usedTips(imported: Boolean, folders: Int, transcripts: Int = 0): Set<Tip> =
    setOfNotNull(Tip.Import.takeIf { imported }, Tip.Folders.takeIf { folders > 0 }) + if (transcripts > 1) firstTranscriptTips else emptyList()

internal fun SharedPreferences.doneTips(): Set<Tip> = Tip.entries.filterTo(mutableSetOf()) { getBoolean(it.preference, false) }

/** The tip will not show by itself again. Call it when the user does what it suggests, such as pinching the wave. */
internal fun SharedPreferences.markTipUsed(tip: Tip) {
    if (!getBoolean(tip.preference, false)) edit { putBoolean(tip.preference, true) }
}

/**
 * One visit to a screen has one chance for tips. It is over once they show, or once the user touches the screen first.
 * [tips] is what this visit shows, one at a time, and [step] the one in the light.
 */
internal data class TipVisit(val place: String = "", val over: Boolean = false, val tips: List<Tip> = emptyList(), val step: Int = 0) {
    val lit get() = tips.getOrNull(step)
    val last get() = step >= tips.lastIndex
    fun at(next: String) = if (next == place) this else TipVisit(next)
    fun touched() = if (over) this else copy(over = true)
    fun showing(due: List<Tip>) = if (over) this else copy(over = true, tips = due, step = 0)
    fun next() = if (last) closed() else copy(step = step + 1)
    fun closed() = copy(tips = emptyList(), step = 0)
}

/** How long a control must stay where it is before the light goes to it. */
private const val STILL_MILLIS = 400L

/** The tip that shows by itself, and the controls it can light. */
@Stable
internal class TipLight(private val saved: MutableState<TipVisit>) {
    val targets = TipTargets()
    val visit get() = saved.value
    val lit get() = visit.lit

    /** The user got there first: nothing may darken the screen under a finger or in the middle of a read. */
    fun touched() { saved.value = visit.touched() }
    fun close() { if (lit != null) saved.value = visit.closed() }
    fun next() { if (lit != null) saved.value = visit.next() }

    /**
     * [place] is null while it is not known yet. [due] show only when the screen is [calm] and their controls have stopped,
     * all of them in view. One whose control is not here is left for another visit. Until then it is not spent. When tips are no longer [allowed] the light goes out.
     */
    @Composable
    fun Watch(preferences: SharedPreferences, place: String?, due: List<Tip>, calm: Boolean, allowed: Boolean) {
        LaunchedEffect(place, due, calm) {
            if (place == null) return@LaunchedEffect
            saved.value = visit.at(place)
            if (due.isEmpty() || !calm || visit.over) return@LaunchedEffect
            val here = targets.settled(due)
            if (visit.over) return@LaunchedEffect
            saved.value = visit.showing(here)
            here.forEach(preferences::markTipUsed)
        }
        LaunchedEffect(allowed) { if (!allowed) close() }
    }
}

private val visitSaver = listSaver<MutableState<TipVisit>, Any>(
    save = { with(it.value) { listOf(place, over, tips.joinToString(",") { tip -> tip.name }, step) } },
    restore = { (place, over, tips, step) ->
        val names = (tips as String).split(",")
        mutableStateOf(TipVisit(place as String, over as Boolean, names.mapNotNull { name -> Tip.entries.firstOrNull { it.name == name } }, step as Int))
     })

@Composable
internal fun rememberTipLight(): TipLight {
    val saved = rememberSaveable(saver = visitSaver) { mutableStateOf(TipVisit()) }
    return remember { TipLight(saved) }
}

/** Those of [due] with a control in view, once it has stopped. */
private suspend fun TipTargets.settled(due: List<Tip>): List<Tip> {
    fun seen() = due.mapNotNull { tip -> this[tip]?.let { tip to it } }
    while (true) {
        val spots = snapshotFlow { seen() }.first { it.isNotEmpty() }
        if (withTimeoutOrNull(STILL_MILLIS) { snapshotFlow { seen() }.first { it != spots } } == null) return spots.map { it.first }
    }
}
