package org.amicoscript.phase0

import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ReaderSummaryUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as PhaseApp
    private val automation get() = instrumentation.uiAutomation

    @Test fun missingModelSetupAndSavedSummaryStayInTheReader() {
        assumeFalse(app.readerModel.ready)
        val id = UUID.randomUUID().toString()
        val seconds = 25
        val frames = seconds * SAMPLE_RATE.toLong()
        val wav = wavHeader(frames) + ByteArray((frames * 2).toInt())
        val clip = app.clips.import("Synthetic reader summary", id) { wav.inputStream() }
        val lines = (1..21).map { Line(it.toDouble(), it + .7, "Synthetic transcript line $it.", id = it - 1) }
        val source = lines[20]
        val point = SummaryPoint("Synthetic saved decision.", source.id, source.start, excerpt = true)
        val run = app.journal.create(clip.id, clip.duration, "test-model", "test-revision")
            .let { app.journal.commit(it, Stitched(lines, emptyList()), Decoded(lines), Window.at(0, clip.duration), 1.0) }
        app.journal.saveMoment(Moment(clip = id, at = source.start, bookmarked = true, note = "Synthetic bookmark"))
        val previous = app.selection.value
        app.selection.value = Selection(id, run.id)
        val activity = instrumentation.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            await("all three tabs with Transcript selected") {
                selected(R.string.transcript) && node(R.string.moments_title) != null && node(R.string.summary_heading) != null
            }
            assertNull(node(R.string.summary_choose))
            await("one play button with the sheet open") { playButtons() == 1 }
            click(R.string.full_transcript)
            await("one play button at full screen") { node(R.string.leave_full_transcript) != null && node(R.string.back) == null && playButtons() == 1 }
            lowerSheet()
            await("one play button in the reduced player") { node(R.string.full_transcript) != null && node(R.string.skip_ahead) == null && playButtons() == 1 }
            lowerSheet()
            await("the open player again") { node(R.string.skip_ahead) != null && playButtons() == 1 }
            click(R.string.summary_heading)
            if (app.readerModel.supported) {
                await("setup actions in the Summary tab") { node(R.string.model_download) != null && node(R.string.reader_model_install) != null }
                assertNull(app.operation.value)
                click(R.string.reader_model_install)
                await("Android file picker") { automation.rootInActiveWindow?.packageName?.contains("documentsui", ignoreCase = true) == true }
                await("the same Summary tab after canceling the file picker") {
                    if (automation.rootInActiveWindow?.packageName?.contains("documentsui", ignoreCase = true) == true) {
                        back()
                        SystemClock.sleep(300)
                    }
                    selected(R.string.summary_heading)
                }
                if (InstrumentationRegistry.getArguments().getString("summaryOffline") == "true") {
                    click(R.string.model_download)
                    await("offline download waits for Wi-Fi") { node(R.string.download_wifi) != null }
                    click(R.string.cancel)
                    await("Models after canceling") { app.preparation.state.value == null && node(R.string.cancel) == null }
                    instrumentation.runOnMainSync { (activity as MainActivity).onBackPressedDispatcher.onBackPressed() }
                    await("the Summary tab again") { selected(R.string.summary_heading) }
                    assertFalse(app.readerModel.ready)
                }
            } else {
                await("unsupported device explanation") { node(requireNotNull(app.readerModel.unsupportedReason)) != null }
                assertNull(node(R.string.model_download))
            }
            instrumentation.runOnMainSync { (activity as MainActivity).onBackPressedDispatcher.onBackPressed() }
            await("Back returns to Transcript") { selected(R.string.transcript) }
            assertTrue(app.journal.saveSummaries(run.id, 0, mapOf(SummaryKind.Points to SummaryNotes(listOf(point), partial = true))))
            app.changed()
            click(R.string.more)
            click(R.string.summary_read)
            await("saved summary shown without a model") {
                selected(R.string.summary_heading) && node(point.text) != null
            }
            assertNull(app.operation.value)
            click(point.text)
            await("cited transcript line revealed") { selected(R.string.transcript) && node(source.text) != null }
            await("player starts at the cited time") {
                node(R.string.pause) != null && generateSequence(node(source.text)) { it.parent }.any {
                    it.stateDescription?.contains(app.getString(R.string.current_line)) == true
                }
            }
            click(R.string.moments_title)
            await("bookmarks and notes are reachable") { node("Synthetic bookmark") != null }
            click(R.string.transcript)
            click(R.string.more)
            click(R.string.correct_current_line)
            await("edit the cited line") {
                val editor = findNode { it.isEditable }
                editor?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Corrected synthetic line.")
                }) == true
            }
            click(R.string.save)
            await("correction saved and summary invalidated") {
                app.journal.readerNotes(run.id) == ReaderNotes(edit = 1) && node(R.string.summary_heading) != null
            }
            click(R.string.summary_heading)
            await("stale summary removed after correction") {
                selected(R.string.summary_heading) && node(point.text) == null &&
                    node(app.readerModel.unsupportedReason ?: R.string.model_download) != null
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish(); app.selection.value = previous }
            app.journal.removeClip(id)
            app.clips.hideForRemoval(id)
            app.clips.eraseRemovedFiles(id)
            app.changed()
        }
    }

    /** Opt in on a disposable device. Downloads the pinned Gemma pack if needed. */
    @Test fun installedGemmaCanGenerateAndCancelRegeneration() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("summaryNative") == "true")
        assumeTrue(app.readerModel.supported)
        val alreadyInstalled = app.readerModel.ready
        val id = UUID.randomUUID().toString()
        val frames = 100L * SAMPLE_RATE
        val wav = wavHeader(frames) + ByteArray((frames * 2).toInt())
        val clip = app.clips.import("Synthetic Gemma summary", id) { wav.inputStream() }
        val activity = instrumentation.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val previous = app.selection.value
        try {
            for ((language, phrases) in listOf(
                "en" to listOf(
                    "The library committee approved a repair to the entrance and agreed to finish the work by Friday.",
                    "The garden committee voted to open the greenhouse and asked the volunteers to bring pots on Monday."),
                "it" to listOf(
                    "Il consiglio della biblioteca ha approvato la riparazione dell’ingresso e ha chiesto di finire i lavori entro venerdì.",
                    "Il gruppo dell’orto ha deciso di aprire la serra e ha chiesto ai volontari di portare i vasi lunedì.")
            )) {
                val lines = (1..96).map { Line(it.toDouble(), it + .7, phrases[(it - 1) / 48], id = it - 1) }
                var run = app.journal.create(clip.id, clip.duration, "test-model", "test-revision")
                while (!run.done) {
                    val window = Window.at(run.cursor, run.duration)
                    val section = lines.filter { it.start >= window.start && it.start < window.end }
                    run = app.journal.commit(run, Stitched(section, emptyList()), Decoded(section, language = language), window, 1.0)
                }
                app.selection.value = Selection(id, run.id)
                await("$language transcript loaded") { selected(R.string.transcript) && node(phrases.first()) != null }
                click(R.string.summary_heading)
                if (!app.readerModel.ready) installGemma()

                click(R.string.summary_points)
                await("$language Gemma summary", timeoutMs = 360_000) {
                    check(app.notices.value == null) { app.notices.value?.message.orEmpty() }
                    app.journal.readerNotes(run.id).summaries.isNotEmpty() && app.operation.value == null
                }
                val saved = app.journal.readerNotes(run.id).summaries.getValue(SummaryKind.Points)
                assertTrue(saved.points.isNotEmpty())
                assertTrue(saved.points.all { point -> lines.any { it.id == point.line && it.start == point.start } })
                if (language == "it") {
                    scrollTo(R.string.summary_regenerate)
                    click(R.string.summary_regenerate)
                    await("Gemma regeneration started") { app.operation.value?.kind == "reader-generate" }
                    click(R.string.cancel)
                    await("Gemma regeneration canceled") { app.operation.value == null }
                    assertEquals(saved, app.journal.readerNotes(run.id).summaries[SummaryKind.Points])
                }
            }
        } finally {
            instrumentation.runOnMainSync {
                app.readerGeneration.cancel()
                activity.finish()
                app.selection.value = previous
            }
            await("reader operation released", timeoutMs = 45_000) { app.operation.value == null }
            if (!alreadyInstalled && app.readerModel.ready) app.readerModel.remove()
            app.journal.removeClip(id)
            app.clips.hideForRemoval(id)
            app.clips.eraseRemovedFiles(id)
            app.changed()
        }
    }

    private fun installGemma() {
        val staged = app.filesDir.resolve("summary-native-pack.litertlm")
        val local = app.cacheDir.resolve("shared/summary-native-pack.litertlm")
        val fromFile = InstrumentationRegistry.getArguments().getString("summaryLocalPack") == "true"
        try {
            if (fromFile) {
                check(local.parentFile?.let { it.isDirectory || it.mkdirs() } == true)
                check(staged.renameTo(local)) { "Stage the pinned test pack in files/summary-native-pack.litertlm" }
                val uri = FileProvider.getUriForFile(app, "${app.packageName}.share", local)
                instrumentation.runOnMainSync { app.readerGeneration.install(uri) }
            } else {
                click(R.string.model_download)
            }
            await("Gemma installed", timeoutMs = 360_000) {
                check(app.notices.value == null) { app.notices.value?.message.orEmpty() }
                app.readerModel.ready && app.operation.value == null
            }
        } finally {
            if (fromFile) local.delete()
        }
    }

    private fun scrollTo(label: Int) = await("scroll to ${app.getString(label)}") {
        if (node(label) != null) true
        else {
            val bounds = Rect()
            automation.rootInActiveWindow?.getBoundsInScreen(bounds)
            if (!bounds.isEmpty) shell("input swipe ${bounds.centerX()} ${bounds.bottom - bounds.height() / 8} " +
                "${bounds.centerX()} ${bounds.top + bounds.height() * 5 / 8} 300")
            false
        }
    }

    private fun back() = shell("input keyevent KEYCODE_BACK")

    private fun shell(command: String) {
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use { it.readBytes() }
    }

    private fun click(label: Int) = click(app.getString(label))
    private fun click(label: String) = await("click $label") {
        var item = node(label)
        while (item != null && !item.isClickable) item = item.parent
        item?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    private fun lowerSheet() = await("lower the transcript") {
        val handle = node(R.string.full_transcript) ?: node(R.string.leave_full_transcript)
        val lower = handle?.actionList?.firstOrNull { it.label == app.getString(R.string.lower_transcript) }
        lower != null && handle.performAction(lower.id)
    }

    private fun playButtons(): Int {
        val labels = listOf(R.string.play, R.string.pause).map(app::getString)
        fun count(item: AccessibilityNodeInfo?): Int = if (item == null) 0 else
            (if (item.isVisibleToUser && item.contentDescription?.toString() in labels) 1 else 0) + (0 until item.childCount).sumOf { count(item.getChild(it)) }
        return count(automation.rootInActiveWindow)
    }

    private fun selected(label: Int): Boolean = generateSequence(node(label)) { it.parent }.any { it.isSelected }

    private fun node(label: Int) = node(app.getString(label))
    private fun node(label: String): AccessibilityNodeInfo? = findNode {
        it.text?.lines()?.contains(label) == true || it.contentDescription?.lines()?.contains(label) == true
    }

    private fun findNode(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        fun find(item: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (item == null) return null
            if (item.isVisibleToUser && predicate(item)) return item
            for (i in 0 until item.childCount) find(item.getChild(i))?.let { return it }
            return null
        }
        return find(automation.rootInActiveWindow)
    }

    private fun await(description: String, timeoutMs: Long = 8_000, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (!condition()) {
            if (SystemClock.elapsedRealtime() >= deadline) {
                val root = automation.rootInActiveWindow
                val tabs = listOf(R.string.transcript, R.string.moments_title, R.string.summary_heading).map {
                    "${app.getString(it)}: visible=${node(it) != null}, selected=${selected(it)}"
                }
                fail("$description. Window: ${root?.packageName}. Tabs: $tabs")
            }
            SystemClock.sleep(70)
        }
    }
}
