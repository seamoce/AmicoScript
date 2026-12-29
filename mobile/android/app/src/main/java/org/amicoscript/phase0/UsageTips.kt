package org.amicoscript.phase0

import android.content.SharedPreferences
import androidx.annotation.StringRes
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.core.content.edit
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Each shows by itself once. All of them can be played again from the settings, in this order. */
internal enum class Tip(@get:StringRes val title: Int, @get:StringRes val detail: Int) {
    Folders(R.string.tip_folders_title, R.string.tip_folders_detail),
    Import(R.string.tip_import_title, R.string.tip_import_detail),
    Pinch(R.string.tip_pinch_title, R.string.tip_pinch_detail);

    val preference get() = "tip$name"
}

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

internal fun readerTip(done: Set<Tip>, seconds: Double, transcribed: Boolean): Tip? =
    Tip.Pinch.takeIf { it !in done && pinchTipDue(seconds, transcribed) }

/** Never during the introduction or any work, and never beside another notice or question. */
internal fun tipsAllowed(introducing: Boolean, working: Boolean, interrupted: Boolean) =
    !introducing && !working && !interrupted

/** A tip covers the screen, so it waits: for the launch screen, a dialog or menu, a notice, and everything that moves. */
internal fun tipsCalm(focused: Boolean, started: Boolean, still: Boolean, notice: Boolean) = focused && started && still && !notice

/** What the user has already done, so its tip has nothing left to say. */
internal fun usedTips(imported: Boolean, folders: Int): Set<Tip> =
    setOfNotNull(Tip.Import.takeIf { imported }, Tip.Folders.takeIf { folders > 0 })

internal fun SharedPreferences.doneTips(): Set<Tip> = Tip.entries.filterTo(mutableSetOf()) { getBoolean(it.preference, false) }

/** The tip will not show by itself again. Call it when the user does what it suggests, such as pinching the wave. */
internal fun SharedPreferences.markTipUsed(tip: Tip) {
    if (!getBoolean(tip.preference, false)) edit { putBoolean(tip.preference, true) }
}

/** One visit to a screen has one chance for a tip. It is over once a tip shows, or once the user touches the screen first. */
internal data class TipVisit(val place: String = "", val over: Boolean = false, val lit: Tip? = null) {
    fun at(next: String) = if (next == place) this else TipVisit(next)
    fun touched() = if (over) this else copy(over = true)
    fun showing(tip: Tip) = if (over) this else copy(over = true, lit = tip)
    fun closed() = copy(lit = null)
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

    /**
     * [place] is null while it is not known yet. [due] shows only when the screen is [calm] and its control has stopped,
     * all of it in view. Until then it is not spent. When tips are no longer [allowed] the light goes out.
     */
    @Composable
    fun Watch(preferences: SharedPreferences, place: String?, due: Tip?, calm: Boolean, allowed: Boolean) {
        LaunchedEffect(place, due, calm) {
            if (place == null) return@LaunchedEffect
            saved.value = visit.at(place)
            if (due == null || !calm || visit.over) return@LaunchedEffect
            targets.settled(due)
            if (visit.over) return@LaunchedEffect
            saved.value = visit.showing(due)
            preferences.markTipUsed(due)
        }
        LaunchedEffect(allowed) { if (!allowed) close() }
    }
}

private val visitSaver = listSaver<MutableState<TipVisit>, Any>(
    save = { listOf(it.value.place, it.value.over, it.value.lit?.name.orEmpty()) },
    restore = { (place, over, lit) -> mutableStateOf(TipVisit(place as String, over as Boolean, Tip.entries.firstOrNull { it.name == lit })) })

@Composable
internal fun rememberTipLight(): TipLight {
    val saved = rememberSaveable(saver = visitSaver) { mutableStateOf(TipVisit()) }
    return remember { TipLight(saved) }
}

private suspend fun TipTargets.settled(tip: Tip) {
    while (true) {
        val spot = snapshotFlow { this[tip] }.filterNotNull().first()
        if (withTimeoutOrNull(STILL_MILLIS) { snapshotFlow { this@settled[tip] }.first { it != spot } } == null) return
    }
}
