package org.amicoscript.phase0

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class LocalPipelineTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private fun work(test: (File) -> Unit) {
        val root = File.createTempFile("phase0-", ".test", instrumentation.targetContext.cacheDir)
        check(root.delete() && root.mkdir())
        try { test(root) } finally { root.deleteRecursively() }
    }

    @Test fun cancelBetweenDecodeAndCommitThenReopenAtSameWindow() = work { root ->
        val file = File(root, "journal")
        var reference: Run? = null
        val clip = Clips(File(root, "clips")).import("silence.wav") { (wavHeader(54 * 16000) + ByteArray(54 * 32000)).inputStream() }
        Journal(file).use { store -> PcmSource(clip).use { pcm ->
            val run = store.create(clip.id, clip.duration, "model", "rev")
            val runner = Runner(store)
            val first = runner.next(run, pcm::read, { samples ->
                assertEquals(28 * SAMPLE_RATE, samples.size)
                assertTrue(samples.all { it == 0f })
                Decoded(listOf(Line(25.55, 26.4, "border cue", listOf(Word("border", 25.55, 26.19), Word("cue", 25.9, 26.4)))))
            }, {})
            reference = first
            assertEquals(1, first.cursor)
            assertEquals("border", store.lines(run.id).single().text)
            var decoded = false
            assertThrows(CancellationException::class.java) {
                runner.next(first, pcm::read, { decoded = true; Decoded(emptyList()) }, { if (decoded) throw CancellationException() })
            }
        } }
        val first = requireNotNull(reference)
        Journal(file).use { store -> PcmSource(clip).use { pcm ->
            assertEquals(first, store.run(first.id))
            val runner = Runner(store)
            assertThrows(IllegalStateException::class.java) {
                runner.next(first.copy(revision = "other"), pcm::read, { Decoded(emptyList()) }, {})
            }
            val second = runner.next(first, pcm::read, { samples ->
                assertEquals(30 * SAMPLE_RATE, samples.size)
                val words = listOf(Word("border", 1.77, 2.4), Word("cue", 1.8, 2.15), Word("again", 2.35, 2.65), Word("again", 2.8, 3.1))
                Decoded(listOf(Line(1.77, 3.1, "border cue again again", words)))
            }, {})
            assertThrows(IllegalStateException::class.java) { runner.next(first, pcm::read, { Decoded(emptyList()) }, {}) }
            val final = runner.next(second, pcm::read, { samples ->
                assertEquals(4 * SAMPLE_RATE, samples.size)
                Decoded(emptyList())
            }, {})
            assertTrue(final.done)
            assertEquals(listOf("border", "cue again again"), store.lines(first.id).map { it.text })
            assertEquals(listOf(0, 1, 2), store.checkpoints(first.id).map { it.getInt("ordinal") })
            assertEquals(0, store.checkpoints(first.id).last().getJSONArray("segments").length())
        } }
    }

    @Test fun compressedAudioSeeksOnOriginalTimelineAcrossWindows() = work { root ->
        val clips = Clips(File(root, "clips"))
        for (ext in listOf("ogg", "m4a", "mp3")) {
            val name = "timeline-tone.$ext"
            val clip = clips.import(name) { instrumentation.context.assets.open(name) }
            assertEquals(31.0, clip.duration, .10)
            PcmSource(clip).use { pcm ->
                val a = pcm.read(Window.at(0, clip.duration))
                val b = pcm.read(Window.at(1, clip.duration))
                assertArrayEquals("The same audio must be read in both windows", a.copyOfRange(24 * SAMPLE_RATE, 28 * SAMPLE_RATE), b.copyOfRange(0, 4 * SAMPLE_RATE), 0f)
                val attack = b.indexOfFirst { abs(it) > .20 } / SAMPLE_RATE.toDouble() + 24
                assertEquals("Original playback time in $ext", 25.25, attack, .06)
                assertTrue(b.copyOfRange(4 * SAMPLE_RATE, b.size).all { abs(it) < .02 })
            }
        }
        assertThrows(Exception::class.java) { clips.import("bad") { byteArrayOf(1, 2, 3).inputStream() } }
        assertEquals(3, clips.list().size)
    }

    @Test fun recordingPartsSurviveReopenAndIdempotentSaveAsOneWav() = work { root ->
        val clips = Clips(File(root, "clips"))
        val dir = File(root, "drafts")
        val drafts = Drafts(dir, clips)
        val id = drafts.begin()
        fun part(sample: Short) = ByteBuffer.allocate(2 * SAMPLE_RATE).order(ByteOrder.LITTLE_ENDIAN).apply {
            repeat(SAMPLE_RATE) { putShort(sample) }
        }.array()
        drafts.append(id, 2, part(1000), 2 * SAMPLE_RATE)
        drafts.append(id, 10, part(9000), 2 * SAMPLE_RATE)
        File(File(dir, id), "11.part").writeBytes(byteArrayOf(42))
        val reopened = Drafts(dir, clips)
        val pending = reopened.pending().single()
        assertEquals(id, pending.id)
        assertTrue(pending.canResume)
        assertNotNull(pending.createdAt)
        val clip = reopened.save(id)
        assertEquals(pending.createdAt, clip.createdAt)
        assertEquals(2.0, clip.duration, .001)
        PcmSource(clip).use { pcm ->
            val audio = pcm.read(Window.at(0, clip.duration))
            assertEquals(1000 / 32768f, audio[8000], .0001f)
            assertEquals(9000 / 32768f, audio[24000], .0001f)
        }
        assertEquals(clip.id, reopened.save(id).id)
        assertTrue(reopened.pending().isEmpty())
        assertEquals(1, clips.list().size)
    }

    @Test fun recoveryKeepsMultipleDraftsIndependentAndNeverUsesTornParts() = work { root ->
        val clips = Clips(File(root, "clips"))
        val draftRoot = File(root, "drafts")
        val old = Drafts(draftRoot, clips)
        val first = old.begin()
        old.append(first, 0, ByteArray(32000), 32000)
        File(File(draftRoot, first), "1.part").writeBytes(byteArrayOf(42))
        val second = old.begin()
        old.append(second, 0, ByteArray(16000), 16000)
        val incomplete = old.begin()
        File(File(draftRoot, incomplete), "0.part").writeBytes(byteArrayOf(42))
        val corrupt = old.begin()
        old.append(corrupt, 0, ByteArray(16000), 16000)
        File(File(draftRoot, corrupt), "1.pcm").writeBytes(byteArrayOf(42))

        val reopened = Drafts(draftRoot, clips)
        val drafts = reopened.pending().associateBy(PendingDraft::id)
        assertEquals(setOf(first, second, incomplete, corrupt), drafts.keys)
        assertTrue(drafts.getValue(first).canResume)
        assertNull(drafts.getValue(incomplete).duration)
        assertNull(drafts.getValue(corrupt).duration)
        assertThrows(IllegalArgumentException::class.java) { reopened.save(incomplete) }
        assertThrows(IllegalArgumentException::class.java) { reopened.save(corrupt) }
        // Resume overwrites the torn temporary part rather than reading or appending to it.
        reopened.append(first, reopened.next(first), ByteArray(16000), 16000)
        assertEquals(1.5, reopened.save(first).duration, .001)
        reopened.discard(second)
        assertEquals(setOf(incomplete, corrupt), reopened.pending().map(PendingDraft::id).toSet())
    }

    @Test fun aDraftHiddenDuringDiscardDoesNotReappearAfterRestart() = work { root ->
        val clips = Clips(File(root, "clips"))
        val folder = File(root, "drafts")
        val store = Drafts(folder, clips)
        val id = store.begin()
        store.append(id, 0, ByteArray(32000), 32000)
        val hidden = File(folder, ".discard-$id")
        File(folder, id).publish(hidden) // Simulate process death before unlinking the private PCM parts.
        val reopened = Drafts(folder, clips)
        assertTrue(reopened.pending().isEmpty())
        assertTrue(hidden.exists())
        reopened.recoverCleanup()
        assertFalse(hidden.exists())
        assertTrue(reopened.pending().isEmpty())
    }

    @Test fun modelRemovalLeavesOtherModelPacksRecordingsAndCheckpointsAlone() = work { root ->
        val modelRoot = File(root, "models")
        val models = Models(instrumentation.targetContext, modelRoot)
        val removed = models.items.first()
        val keep = models.items.last()
        fun modelDir(model: Model) = File(modelRoot, "${model.id}-${model.revision.substringAfter(':')}")
        fun seedReceipt(model: Model) {
            val dir = modelDir(model)
            check(dir.mkdir())
            // Sparse placeholders prove storage behavior only. Never load these as weights.
            for (file in model.files) java.io.RandomAccessFile(File(dir, file.name), "rw").use { it.setLength(file.size) }
            File(dir, "receipt.json").writeText(JSONObject().put("revision", model.revision).toString())
        }
        seedReceipt(removed)
        seedReceipt(keep)
        val older = File(modelRoot, "${removed.id}-${"0".repeat(64)}").apply { check(mkdir()) }
        val hidden = File(modelRoot, ".remove-${keep.id}-${"0".repeat(64)}").apply { check(mkdir()) }
        assertTrue(models.storage(removed).bytes >= removed.bytes)
        assertTrue(models.storage(keep).removalPending)
        assertTrue(models.cleanStaging())
        assertFalse(hidden.exists())

        val clips = Clips(File(root, "clips"))
        val clip = clips.import("measure.wav") { (wavHeader(27L * SAMPLE_RATE) + ByteArray(54 * SAMPLE_RATE)).inputStream() }
        Journal(File(root, "journal")).use { journal ->
            val run = journal.create(clip.id, clip.duration, removed.id, removed.revision)
            val saved = Runner(journal).next(run, { FloatArray(1) }, { Decoded(listOf(Line(.2, .4, "Saved text"))) }, {})
            models.remove(removed)
            models.remove(removed) // Idempotent retry.
            assertFalse(models.storage(removed).hasFiles)
            assertFalse(older.exists())
            assertTrue(models.ready(keep))
            assertEquals(clip, clips.get(clip.id))
            assertEquals(saved, journal.run(saved.id))
            assertEquals("Saved text", journal.lines(saved.id).single().text)
            seedReceipt(removed)
            assertTrue(models.ready(removed))
            val resumed = Runner(journal).next(saved, { FloatArray(1) }, { Decoded(emptyList()) }, {})
            assertTrue(resumed.done)
        }
    }

    @Test fun estimateCountsOnlyWindowsWithTheAppVisible() = work { root ->
        val model = Models(instrumentation.targetContext, File(root, "models")).items.first()
        fun Journal.finish(vararg windows: Pair<Boolean?, Double>): Run {
            var run = create("clip", windows.size * OWNED.toDouble(), model.id, model.revision)
            windows.forEachIndexed { index, (visible, seconds) ->
                val window = Window.at(index, run.duration)
                val line = Line(window.start + 1, window.start + 2, "Saved text", id = index)
                run = commit(run, Stitched(listOf(line), emptyList()), Decoded(listOf(line)), window, seconds,
                    visible?.let { WindowConditions(it, screenOn = it, allowedCpus = "0-3") })
            }
            return run
        }
        Journal(File(root, "journal")).use { journal ->
            assertNull(journal.transcriptionPace(model))
            val older = journal.finish(null to 2.0, null to 20.0) // Saved before windows recorded visibility.
            repeat(2) { assertEquals(TranscriptionPace(26.0, 2.0), journal.transcriptionPace(model)) }
            assertFalse(journal.checkpoints(older.id).first().has("conditions"))
            val mixed = journal.finish(true to 3.0, false to 21.0)
            assertEquals(TranscriptionPace(26.0, 3.0), journal.transcriptionPace(model))
            assertEquals("0-3", journal.checkpoints(mixed.id).last().getJSONObject("conditions").getString("allowedCpus"))
            assertEquals(24.0, mixed.processingSeconds, 0.0)
            journal.finish(false to 19.0, false to 22.0) // Entirely in the background: keep the earlier pace.
            assertEquals(TranscriptionPace(26.0, 3.0), journal.transcriptionPace(model))
            journal.removeClip("clip")
            assertNull(journal.transcriptionPace(model))
        }
    }

    @Test fun deletionRetriedAfterReopenDoesNotResurrectAudioOrEraseAnotherClip() = work { root ->
        val audioRoot = File(root, "clips")
        val draftRoot = File(root, "drafts")
        val journalFile = File(root, "journal")
        val clips = Clips(audioRoot)
        val drafts = Drafts(draftRoot, clips)
        val draft = drafts.begin()
        drafts.append(draft, 0, ByteArray(32000), 32000)
        val original = wavHeader(16000) + ByteArray(32000)
        // Simulate process death after saving the clip, before clearing its recording draft.
        val clip = clips.import("remove.wav", draft) { original.inputStream() }
        val keep = clips.import("keep.wav") { (wavHeader(8000) + ByteArray(16000)).inputStream() }
        val savedRunIds = Journal(journalFile).use { journal ->
            val deleted = listOf("parakeet", "whisper").map { model ->
                val run = journal.create(clip.id, clip.duration, model, "pin")
                Runner(journal).next(run, { FloatArray(SAMPLE_RATE) }, { Decoded(listOf(Line(.2, .4, "Saved text"))) }, {})
                journal.attempt(run.id, model, JSONObject().put("status", "complete"))
                run.id
            }
            journal.create(keep.id, keep.duration, "whisper", "pin")
            clips.hideForRemoval(clip.id) // durable first step; imagine the OS stops the app here
            deleted
        }
        val reopened = Clips(audioRoot)
        val recoveredDrafts = Drafts(draftRoot, reopened)
        assertNull(reopened.get(clip.id))
        assertTrue(recoveredDrafts.pending().isEmpty())
        Journal(journalFile).use { journal ->
            val removal = ClipRemoval(reopened, recoveredDrafts, journal)
            assertTrue(removal.recover())
            assertTrue(removal.recover())
            assertEquals(listOf(keep.id), reopened.list().map { it.id })
            assertTrue(keep.source.isFile)
            assertFalse(clip.source.exists())
            assertFalse(clip.pcm.exists())
            assertTrue(recoveredDrafts.pending().isEmpty())
            assertNull(recoveredDrafts.getPending(draft))
            assertEquals(1, journal.runsFor(keep.id).size)
            for (id in savedRunIds) {
                assertNull(journal.run(id))
                assertTrue(journal.checkpoints(id).isEmpty())
                assertTrue(journal.attempts(id).isEmpty())
            }
            assertNotEquals(clip.id, reopened.import("remove again.wav") { original.inputStream() }.id)
        }
    }

    @Test fun clipDatesPersistWithoutInventingDatesForOldReceipts() = work { root ->
        val audioRoot = File(root, "clips")
        val clips = Clips(audioRoot)
        val clip = clips.import("timed.wav") { (wavHeader(SAMPLE_RATE.toLong()) + ByteArray(2 * SAMPLE_RATE)).inputStream() }
        assertNotNull(clip.createdAt)
        assertEquals(clip.createdAt, Clips(audioRoot).get(clip.id)?.createdAt)

        val receipt = File(clip.source.parentFile, "receipt.json")
        val old = JSONObject(receipt.readText()).apply { remove("createdAt") }
        receipt.writeText(old.toString())
        val reopened = requireNotNull(Clips(audioRoot).get(clip.id))
        assertNull(reopened.createdAt)
        assertEquals(clip.name, reopened.name)
        assertEquals(clip.sha, reopened.sha)
    }

    @Test fun renamePersistsWithoutTouchingTheFileNameOrderOrAudio() = work { root ->
        val audioRoot = File(root, "clips")
        val clips = Clips(audioRoot)
        val original = wavHeader(16000) + ByteArray(32000)
        val clip = clips.import("voice.wav") { original.inputStream() }
        val context = instrumentation.targetContext
        assertNull(clip.title)
        val directory = requireNotNull(clip.source.parentFile)
        check(directory.setLastModified(1_000_000_000_000))

        assertEquals("Budget meeting", clips.rename(clip.id, "  Budget\n meeting ").title)
        val reopened = requireNotNull(Clips(audioRoot).get(clip.id))
        assertEquals(clip.copy(title = "Budget meeting"), reopened)
        assertEquals("Budget meeting", reopened.displayTitle(context, java.util.Locale.ENGLISH))
        assertEquals(1_000_000_000_000, directory.lastModified())
        assertThrows(IllegalArgumentException::class.java) { clips.rename(clip.id, " \n ") }
        // Importing the same audio again keeps the chosen title.
        assertEquals("Budget meeting", clips.import("again.wav") { original.inputStream() }.title)

        // A title write interrupted before publication leaves the old one, and launch clears the leftover.
        val torn = File(audioRoot, ".import-torn").apply { writeText("{") }
        Clips(audioRoot).cleanStaging()
        assertFalse(torn.exists())
        assertEquals(listOf("Budget meeting"), clips.list().map { it.title })
        clips.hideForRemoval(clip.id)
        assertThrows(IllegalArgumentException::class.java) { clips.rename(clip.id, "Too late") }
    }

    @Test fun correctionsReachReadingSearchAndReopenWithoutChangingCheckpoints() = work { root ->
        val file = File(root, "journal")
        fun decoded(vararg lines: Line) = { _: FloatArray -> Decoded(lines.toList()) }
        val word = Line(3.0, 3.5, "apointment", listOf(Word("apointment", 3.0, 3.5)))
        var id = ""
        var other = ""
        var saved = emptyList<String>()
        Journal(file).use { journal ->
            val run = journal.create("clip", 54.0, "model", "pin")
            id = run.id
            Runner(journal).next(run, { FloatArray(1) }, decoded(word, Line(7.0, 8.0, "budget")), {})
            other = journal.create("clip", 54.0, "other", "pin").id
            Runner(journal).next(requireNotNull(journal.run(other)), { FloatArray(1) }, decoded(word), {})
            saved = journal.checkpoints(id).map(JSONObject::toString)
            journal.correct(id, 0, "  Appointment in Rome ")
            assertThrows(IllegalArgumentException::class.java) { journal.correct(id, 0, "  ") }
            assertThrows(NoSuchElementException::class.java) { journal.correct(id, 99, "nothing here") }
        }
        Journal(file).use { journal ->
            val lines = journal.lines(id)
            assertEquals(listOf("Appointment in Rome", "budget"), lines.map(Line::text))
            assertEquals(listOf(true, false), lines.map(Line::edited))
            assertTrue(lines.first().words.isEmpty())
            assertEquals(word.start, lines.first().start, 0.0)
            assertEquals(saved, journal.checkpoints(id).map(JSONObject::toString))
            assertEquals("apointment", journal.lines(other).single().text)
            assertEquals(0, journal.firstLine(id, { it.contains("rome", ignoreCase = true) })?.id)
            assertNull(journal.firstLine(id, { it.contains("apointment") }))

            // The unfinished run still resumes, and its new lines do not collide with the correction.
            Runner(journal).next(requireNotNull(journal.run(id)), { FloatArray(1) }, decoded(Line(9.0, 9.5, "later")), {})
            assertEquals(listOf("Appointment in Rome", "budget", "later"), journal.lines(id).map(Line::text))

            journal.correct(id, 0, "apointment") // Typing the original back is a restore.
            assertFalse(journal.lines(id).first().edited)
            journal.correct(id, 1, "Budget 2027")
            journal.correct(id, 1, null)
            assertEquals("budget", journal.lines(id)[1].text)
            journal.correct(id, 1, "Budget 2027")
            journal.removeClip("clip")
            assertTrue(journal.lines(id).isEmpty())
        }
    }

    @Test fun foldersAndTagsUpgradeAnOldJournalAndGoAwayWithTheirRecording() = work { root ->
        val file = File(root, "journal")
        val run = Journal(file).use { it.create("a", 30.0, "whisper", "pin") }
        // A journal written before folders existed has only the original tables.
        android.database.sqlite.SQLiteDatabase.openDatabase(file.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE).use { db ->
            listOf("folders", "clip_folder", "clip_tag", "edits").forEach { db.execSQL("DROP TABLE $it") }
        }
        Journal(file).use { journal ->
            assertEquals(run, journal.run(run.id))
            val store = journal.organization
            val work = store.createFolder("  Work ")
            val ideas = store.createFolder("Àncora")
            assertEquals("Work", work.name)
            assertThrows(FolderExists::class.java) { store.createFolder("WORK") }
            assertThrows(FolderExists::class.java) { store.createFolder("àncora") }
            assertThrows(IllegalArgumentException::class.java) { store.createFolder("  ") }
            store.move(listOf("a", "b"), work.id)
            store.move(listOf("b"), ideas.id)
            assertThrows(IllegalArgumentException::class.java) { store.move(listOf("a"), "missing") }
            store.addTag(" #Budget  Review ", listOf("a", "b"))
            store.addTag("budget review", listOf("a"))
            store.addTag("radio", listOf("a"))
            assertThrows(IllegalArgumentException::class.java) { store.addTag(" # ", listOf("a")) }
        }
        Journal(file).use { journal ->
            val store = journal.organization
            val saved = store.snapshot()
            assertEquals(listOf("budget-review", "radio"), saved.tags("a"))
            assertEquals(listOf("budget-review" to 2, "radio" to 1), saved.tagCounts)
            val work = saved.folders.single { it.name == "Work" }
            val filter = LibraryFilter(LibraryPlace(work.id))
            assertTrue(saved.includes(filter, "a"))
            assertFalse(saved.includes(filter, "b"))
            assertTrue(saved.includes(LibraryFilter(LibraryPlace(null)), "c"))
            assertFalse(saved.includes(LibraryFilter(LibraryPlace(null)), "a"))

            store.deleteFolder(work.id)
            assertNull(store.snapshot().folder("a"))
            assertEquals(LibraryFilter(), store.snapshot().kept(filter))
            store.move(listOf("a"), store.snapshot().folders.single().id)
            journal.removeClip("a")
            val left = store.snapshot()
            assertEquals(setOf("b"), left.folderOf.keys)
            assertEquals(setOf("b"), left.tagsOf.keys)
            assertEquals(LibraryFilter(), left.kept(LibraryFilter(tags = listOf("radio"))))
            store.removeTag("budget-review", listOf("b"))
            assertTrue(store.snapshot().tagsOf.isEmpty())
        }
    }

    @Test fun deletingSeveralRecordingsLeavesTheOthers() = work { root ->
        val clips = Clips(File(root, "clips"))
        val made = (1..3).map { n -> clips.import("$n.wav") { (wavHeader(8000L * n) + ByteArray(16000 * n)).inputStream() } }
        Journal(File(root, "journal")).use { journal ->
            made.forEach { journal.create(it.id, it.duration, "whisper", "pin") }
            ClipRemoval(clips, Drafts(File(root, "drafts"), clips), journal).remove(made.take(2).map(Clip::id))
            assertEquals(listOf(made[2].id), clips.list().map(Clip::id))
            assertTrue(clips.pendingRemovals().isEmpty())
            assertEquals(listOf(0, 0, 1), made.map { journal.runsFor(it.id).size })
        }
    }

    @Test fun libraryLookupSkipsSilentWindowsAndReturnsTheCommittedLineInTheChosenRun() = work { root ->
        Journal(File(root, "journal")).use { journal ->
            val run = journal.create("clip", 54.0, "first-model", "pin")
            val runner = Runner(journal)
            val silent = runner.next(run, { FloatArray(1) }, { Decoded(emptyList()) }, {})
            assertNull(journal.firstLine(run.id))
            val second = runner.next(silent, { FloatArray(1) }, {
                Decoded(listOf(Line(3.0, 3.5, "opening words"), Line(7.0, 8.0, "budget estimate")))
            }, {})
            runner.next(second, { FloatArray(1) }, { Decoded(emptyList()) }, {})
            assertEquals("opening words", journal.firstLine(run.id)?.text)
            val match = journal.firstLine(run.id, { it.contains("BUDGET", ignoreCase = true) })
            assertEquals(journal.lines(run.id).last(), match)
            assertTrue(requireNotNull(match).start > 26)
            val other = journal.create("clip", 54.0, "other-model", "pin")
            assertNull(journal.firstLine(other.id, { it.contains("budget") }))
        }
    }

    @Test fun desktopJsonUsesSameTimestampAndWordFields() {
        val fixture = instrumentation.context.assets.open("desktop-transcript.json").bufferedReader().use { JSONObject(it.readText()) }
        val lines = fixture.getJSONArray("segments").list { it.line() }
        assertEquals("Ciao, perché?", lines.first().text)
        assertEquals(.43, lines.first().json().getJSONArray("words").getJSONObject(1).getDouble("start"), .00001)
        assertFalse(lines.last().json().has("words"))
        assertEquals(26.02, lines.last().start, .00001)
    }
}
