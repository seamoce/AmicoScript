package org.amicoscript.phase0

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.zip.ZipInputStream

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class LibraryBackupTest {
    @get:Rule val folder = TemporaryFolder()
    private val move: (File, File) -> Unit = { from, to -> Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE) }
    private val disk = BackupDisk(sync = {}, publish = move)

    @Test fun roundTripMergesFoldersAndSkipsExistingRecordingsWithoutChangingThem() = withLibraries { source, target ->
        val first = source.clip(title = "Alfa", date = 1_755_000_123_456)
        val second = source.clip(title = "Beta", frames = SAMPLE_RATE * 32)
        val existing = source.clip(title = "Do not replace")
        val clipOnTarget = target.clip(id = existing.id, title = "My local title", frames = SAMPLE_RATE * 4)
        val onlyLocal = target.clip(title = "Local only")
        val shared = source.org.createFolder("Giardino")
        val empty = source.org.createFolder("Vuoto")
        val localFolder = target.org.createFolder("gIArdInO")
        val localOnlyFolder = target.org.createFolder("Local only")
        source.org.move(listOf(first.id, existing.id), shared.id)
        source.org.addTag("#giro mattutino", listOf(first.id, second.id, existing.id))
        source.org.addTag("#piante", listOf(first.id))
        target.org.move(listOf(existing.id, onlyLocal.id), localOnlyFolder.id)
        target.org.addTag("keep", listOf(existing.id))

        val original = source.oneLine(first, "Prima frase")
        source.journal.correct(original.id, 0, "Frase corretta")
        val notes = SummaryNotes(listOf(SummaryPoint("Riassunto inventato", 0, 0.1, false)), partial = true)
        val summaries = mapOf(SummaryKind.Points to notes, SummaryKind.Tasks to SummaryNotes(emptyList(), partial = false),
            SummaryKind.Minutes to SummaryNotes(listOf(SummaryPoint("Un tratto inventato", 0, 0.1, false, end = 0.2, firm = true)), partial = false))
        assertTrue(source.journal.saveSummaries(original.id, 1, summaries))
        assertTrue(source.journal.saveSuggestedTitle(original.id, 1, "Un titolo suggerito"))
        val localRun = target.oneLine(clipOnTarget, "Testo da lasciare com’è")
        source.oneLine(existing, "Da ignorare")
        val incomplete = source.oneLine(second, "Posso riprendere da qui")
        val older = source.oneLine(first, "Un’altra trascrizione")
        assertTrue(source.journal.declineSummary(older.id, 0))
        source.journal.attempt(original.id, uuid(), JSONObject().put("diagnostics", "private"))
        source.journal.savePeople(first.id, listOf("Ada", "Grace"))
        val carla = uuid()
        val speaker = SpeakerLabels(listOf(carla), listOf(VoiceTurn(0.0, 1.0, carla)), mapOf(0 to carla), mapOf(carla to "Ada"),
            confirmed = true, overrides = listOf(VoiceOverride(0, VoiceTurn(.1, .5, carla))), merged = setOf(carla))
        source.journal.saveSpeakers(original.id, speaker)
        val bookmark = source.journal.saveMoment(Moment(clip = first.id, at = .3, bookmarked = true, name = "Qui", note = "Una nota"))
        val note = source.journal.saveMoment(Moment(clip = second.id, at = 27.1, bookmarked = false, note = "Solo una nota"))
        File(first.pcm.parentFile, "wave-v1").writeText("Derived data that must not travel")
        val modified = first.pcm.parentFile!!.lastModified()

        val file = source.save()
        assertEquals(BackupResult(2, 1), target.restore(file))
        val restored = target.clips.get(first.id)!!
        assertEquals(first.title, restored.title)
        assertEquals(first.name, restored.name)
        assertEquals(first.createdAt, restored.createdAt)
        assertEquals(first.sha, restored.sha)
        assertEquals(first.frames, restored.frames)
        assertEquals(first.importSeconds, restored.importSeconds, 0.0)
        assertEquals(modified, restored.pcm.parentFile!!.lastModified())
        assertArrayEquals(first.source.readBytes(), restored.source.readBytes())
        assertArrayEquals(first.pcm.readBytes(), restored.pcm.readBytes())
        assertFalse(File(restored.pcm.parentFile, "wave-v1").exists())
        assertEquals(listOf(older, original), target.journal.runsFor(first.id))
        assertEquals(incomplete, target.journal.runsFor(second.id).single())
        assertFalse(incomplete.done)
        assertEquals("Frase corretta", target.journal.lines(original.id).single().text)
        assertEquals(listOf(Word("Prima", .1, .2)), target.journal.checkpoints(original.id).single().getJSONArray("segments")
            .getJSONObject(0).getJSONArray("words").list { it.word() })
        assertFalse(target.journal.checkpoints(original.id).single().has("conditions"))
        assertTrue(target.journal.attempts(original.id).isEmpty())
        assertEquals(ReaderNotes(1, summaries, "Un titolo suggerito"), target.journal.readerNotes(original.id))
        assertTrue(target.journal.readerNotes(older.id).summaryDeclined)
        assertEquals(listOf("Ada", "Grace"), target.journal.people(first.id))
        assertEquals(speaker, target.journal.speakers(original.id))
        assertEquals(bookmark, target.journal.moments(first.id).single())
        assertEquals(note, target.journal.moments(second.id).single())
        val organized = target.org.snapshot()
        assertEquals(localFolder, organized.folder(first.id))
        assertEquals(listOf(empty.name, localFolder.name, localOnlyFolder.name).sorted(), organized.folders.map(Folder::name).sorted())
        assertEquals(listOf("giro-mattutino", "piante"), organized.tags(first.id))
        assertEquals(clipOnTarget, target.clips.get(existing.id))
        assertEquals(onlyLocal, target.clips.get(onlyLocal.id))
        assertEquals(listOf(localRun), target.journal.runsFor(existing.id))
        assertEquals(localOnlyFolder, organized.folder(existing.id))
        assertEquals(listOf("keep"), organized.tags(existing.id))
        assertEquals(BackupResult(0, 3), target.restore(file))
        assertEquals(organized, target.org.snapshot())
        assertNoStaging(target)
    }

    @Test fun fourHoursAndFortyThousandWordsInEachOfFourRunsRoundTrip() = withLibraries { source, target ->
        val clip = source.longClip()
        val runIds = List(4) { version -> source.longRun(clip, version).id }
        val archive = folder.newFile("long-backup.zip")
        archive.outputStream().use { assertEquals(BackupSaveResult(1, 0), source.backup.save(it)) }
        assertEquals(BackupResult(1, 0), target.backup.restore({ archive.inputStream() }, archive.length()))
        assertEquals(MAX_FRAMES, target.clips.get(clip.id)?.frames)
        assertEquals(runIds.reversed(), target.journal.runsFor(clip.id).map(Run::id))
        for (run in runIds) {
            assertTrue(target.journal.run(run)!!.done)
            assertEquals(40_000, target.journal.lines(run).sumOf { it.words.size })
        }
        assertNoStaging(source)
        assertNoStaging(target)
    }

    @Test fun anUnreadableRecordingIsOmittedAndTheOthersAreSealedAndRestorable() = withLibraries { source, target ->
        val first = source.clip(title = "First")
        val damagedAudio = source.clip(title = "Invalid source digest")
        val damagedReceipt = source.clip(title = "Invalid receipt")
        val last = source.clip(title = "Last")
        RandomAccessFile(damagedAudio.source, "rw").use { it.seek(48); it.write(255) }
        File(damagedReceipt.source.parentFile, "receipt.json").writeText("{")
        val output = ByteArrayOutputStream()
        val seen = mutableSetOf<BackupPosition>()
        val save = source.backup.save(output, BackupWork { it.position?.let(seen::add) })
        assertEquals(BackupSaveResult(2, 2), save)
        assertEquals((1..4).map { BackupPosition(it, 4) }.toSet(), seen)
        val archive = output.toByteArray()
        ZipInputStream(archive.inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.forEach { entry ->
                assertFalse(entry.name.contains(damagedAudio.id) || entry.name.contains(damagedReceipt.id))
            }
        }
        assertEquals(BackupResult(2, 0), target.restore(archive))
        assertEquals(setOf(first.id, last.id), target.clips.list().map(Clip::id).toSet())
        assertNoStaging(source)
    }

    @Test fun whenNoneCanBeReadTheSaveFailsInsteadOfLeavingAnEmptyBackup() = withLibraries { source, target ->
        source.clip().source.delete()
        val output = ByteArrayOutputStream()
        assertThrows(InvalidBackup::class.java) { source.backup.save(output) }
        assertThrows(InvalidBackup::class.java) { target.restore(output.toByteArray()) }
        assertNoStaging(source)
    }

    @Test fun missingZipDirectoryAndAnyAlteredBytesAreRejectedWithoutTouchingLibrary() = withLibraries { source, target ->
        source.clip()
        val archive = source.save()
        assertThrows(InvalidBackup::class.java) { target.restore(archive.copyOf(archive.size - 100)) }
        // ZIP's DOS timestamp is not covered by the entry CRC or source audio hash. The archive seal covers it.
        archive[10] = (archive[10].toInt() xor 1).toByte()
        assertThrows(InvalidBackup::class.java) { target.restore(archive) }
        assertTrue(target.clips.list().isEmpty())
        assertNoStaging(target)
    }

    @Test fun hostileEntryNamesAndIdsAndMalformedJsonAreRejectedButNewerVersionIsDistinct() = withLibraries { _, target ->
        val empty = """{"format":"amicoscript.android.library","version":1,"recordings":[],"folders":[]}"""
        assertThrows(InvalidBackup::class.java) { target.restore(zip(empty, "../../escaped")) }
        assertThrows(InvalidBackup::class.java) { target.restore(zip(empty.replace("\"recordings\":[]", "\"recordings\":[\"../escape\"]"))) }
        assertThrows(InvalidBackup::class.java) { target.restore(zip(empty.dropLast(1))) }
        assertThrows(InvalidBackup::class.java) { target.restore(zip(empty.dropLast(1) + ",\"version\":1}")) }
        val deep = "[".repeat(64) + "0" + "]".repeat(64)
        assertThrows(InvalidBackup::class.java) { target.restore(zip(empty.dropLast(1) + ",\"extra\":$deep}")) }
        assertThrows(NewerBackup::class.java) { target.restore(zip(empty.replace("\"version\":1", "\"version\":2"), sealed = false)) }
        assertTrue(target.clips.root.listFiles()!!.isEmpty())
        assertNoStaging(target)
    }

    @Test fun restoreProgressContinuesAcrossReadingUnpackingAndFinishing() = withLibraries { source, target ->
        source.clip()
        val backup = source.save()
        val progress = mutableListOf<BackupProgress>()
        target.restore(backup, BackupWork { progress.add(it) })
        val fractions = progress.mapNotNull(BackupProgress::fraction)
        assertTrue("Restore progress went backwards: $fractions", fractions.zipWithNext().all { (before, after) -> after >= before })
        assertEquals(0f, fractions.first())
        assertEquals(.3f, progress.last { it.step == BackupStep.Reading }.fraction)
        assertEquals(.3f, progress.first { it.step == BackupStep.Restoring }.fraction)
        assertEquals(BackupProgress(BackupStep.Finishing, 1f), progress.last())

        progress.clear()
        target.backup.restore({ backup.inputStream() }, work = BackupWork { progress.add(it) })
        assertTrue(progress.filter { it.step == BackupStep.Reading }.all { it.fraction == null })
        assertEquals(.3f, progress.first { it.step == BackupStep.Restoring }.fraction)
        assertEquals(1f, progress.last().fraction)
    }

    @Test fun cancellationDuringRestoreOrSaveDoesNotPublishAndCannotProduceAValidArchive() = withLibraries { source, target ->
        source.clip()
        source.org.createFolder("Empty during cancel")
        val backup = source.save()
        lateinit var restoreWork: BackupWork
        restoreWork = BackupWork { if (it.step == BackupStep.Restoring && (it.fraction ?: 0f) > .3f) assertTrue(restoreWork.cancel()) }
        assertThrows(BackupCanceled::class.java) { target.restore(backup, restoreWork) }
        assertTrue(target.clips.list().isEmpty())
        assertTrue(target.org.snapshot().folders.isEmpty())
        assertNoStaging(target)
        val output = ByteArrayOutputStream()
        lateinit var saveWork: BackupWork
        saveWork = BackupWork { if (it.step == BackupStep.Saving && (it.fraction ?: 0f) > 0) assertTrue(saveWork.cancel()) }
        assertThrows(BackupCanceled::class.java) { source.backup.save(output, saveWork) }
        assertThrows(InvalidBackup::class.java) { target.restore(output.toByteArray()) }
        assertNoStaging(target)
    }

    @Test fun refusesNoSpaceBeforeOpeningInputAndCleansUpIfUnpackingWouldUseTheReserve() = withLibraries { source, target ->
        source.clip()
        val file = source.save()
        val tooFull = LibraryBackup(target.clips, target.journal, disk = BackupDisk({ DISK_RESERVE }, {}, move))
        assertThrows(BackupNoSpace::class.java) { tooFull.restore({ error("Must check before opening") }, file.size.toLong()) }
        assertNoStaging(target)
        // Room to copy the small compressed ZIP, but not to stage the expanded audio as well.
        val littleSpace = BackupDisk({ dir -> DISK_RESERVE + file.size - File(dir, "incoming.zip").length() }, {}, move)
        val crowded = LibraryBackup(target.clips, target.journal, disk = littleSpace)
        assertThrows(BackupNoSpace::class.java) { crowded.restore({ file.inputStream() }, file.size.toLong()) }
        assertTrue(target.clips.list().isEmpty())
        assertNoStaging(target)
    }

    @Test fun failureAfterPublishingAnAudioDirectoryRollsBackAudioAndSqlite() = withLibraries { source, target ->
        val new = source.clip()
        source.oneLine(new, "Must not survive")
        source.org.createFolder("Must not survive")
        val onTarget = target.clip()
        val archive = source.save()
        val fail = BackupDisk(sync = {}, publish = { from, to ->
            move(from, to)
            if (to == File(target.clips.root, new.id)) throw IOException("Simulated publication failure")
        })
        val failingEngine = LibraryBackup(target.clips, target.journal, disk = fail)
        assertThrows(IOException::class.java) { failingEngine.restore({ archive.inputStream() }) }
        assertEquals(listOf(onTarget), target.clips.list())
        assertTrue(target.org.snapshot().folders.isEmpty())
        assertTrue(target.journal.runsFor(new.id).isEmpty())
        assertNoStaging(target)
    }

    @Test fun launchRecoveryDistinguishesACommittedRestoreFromAnInterruptedOne() = withLibraries { _, target ->
        val existing = target.clip()
        val recovered = target.clip()
        val token = uuid()
        val staging = File(target.clips.root, ".library-restore").apply { mkdir() }
        val marker = File(staging, "publish.txt")
        marker.writeText("$token\n${recovered.id}")
        target.journal.restoreBackup(token, emptyList()) { _, _ -> }
        recoverLibraryBackup(target.clips, { target.journal }, disk)
        assertNotNull(target.clips.get(recovered.id))
        assertNoStaging(target)
        val uncommitted = target.clip()
        staging.mkdir()
        marker.writeText("${uuid()}\n${uncommitted.id}")
        recoverLibraryBackup(target.clips, { target.journal }, disk)
        assertNotNull(target.clips.get(existing.id))
        assertNotNull(target.clips.get(recovered.id))
        assertNull(target.clips.get(uncommitted.id))
        assertNoStaging(target)
    }

    @Test @Config(shadows = [DiskOs::class, WavExtractor::class])
    fun aRecordingImportedWhileItsBackupIsUnpackedIsKept() = withLibraries { source, target ->
        val clip = source.clip()
        source.oneLine(clip, "From the backup")
        val archive = source.save()
        var imported: Clip? = null
        val result = target.restore(archive, BackupWork {
            if (it.step == BackupStep.Restoring && imported == null) imported = target.clips.import("Mine.wav", clip.id) { inventedWav().inputStream() }
        })
        assertEquals(BackupResult(0, 1), result)
        assertEquals(listOf(imported), target.clips.list())
        assertTrue(target.journal.runsFor(clip.id).isEmpty())
        assertNoStaging(target)
    }

    @Test @Config(shadows = [DiskOs::class, WavExtractor::class])
    fun anImportCannotTakeAnIdBetweenTheCheckAndTheRenameOfARestore() = withLibraries { source, target ->
        val clip = source.clip()
        val archive = source.save()
        val input = HeldStream(inventedWav())
        inBackground { background ->
            val import = background.submit<Clip> { target.clips.import("Mine.wav", clip.id) { input } }
            input.awaitRead()
            // This runs inside the SQLite transaction: the import must be able to finish without it.
            val disk = BackupDisk(sync = {}, publish = { from, to ->
                if (to == File(target.clips.root, clip.id)) {
                    input.release()
                    assertTrue(failure(import) is IllegalStateException)
                }
                move(from, to)
            })
            assertEquals(BackupResult(1, 0), LibraryBackup(target.clips, target.journal, disk = disk).restore({ archive.inputStream() }))
        }
        assertEquals(clip.sha, target.clips.list().single().sha)
        assertEquals(listOf(clip.id), target.clips.root.list()!!.toList())
    }

    @Test @Config(shadows = [DiskOs::class, WavExtractor::class])
    fun anImportThatEndsAfterTheRestoreReturnsTheRestoredRecording() = withLibraries { source, target ->
        val clip = source.clip()
        val archive = source.save()
        val input = HeldStream(inventedWav())
        inBackground { background ->
            val import = background.submit<Clip> { target.clips.import("Mine.wav", clip.id) { input } }
            input.awaitRead()
            assertEquals(BackupResult(1, 0), target.restore(archive))
            input.release()
            assertEquals(clip.sha, import.soon().sha)
        }
        assertEquals(listOf(clip.id), target.clips.root.list()!!.toList())
    }

    @Test @Config(shadows = [DiskOs::class, WavExtractor::class])
    fun aRestoreThatStopsBeforeItsIntentGivesTheIdBack() = withLibraries { source, target ->
        val clip = source.clip()
        val archive = source.save()
        val fail = BackupDisk(sync = {}, publish = { _, to -> if (to.name == "publish.txt") throw IOException("Simulated") else error("Too late") })
        assertThrows(IOException::class.java) { LibraryBackup(target.clips, target.journal, disk = fail).restore({ archive.inputStream() }) }
        val imported = target.clips.import("Mine.wav", clip.id) { inventedWav().inputStream() }
        assertEquals(listOf(imported), target.clips.list())
        assertNoStaging(target)
    }

    private fun assertNoStaging(library: Library) {
        assertFalse(File(library.clips.root, ".library-restore").exists())
        assertFalse(File(library.clips.root, ".library-save").exists())
    }

    private fun zip(manifest: String, extra: String? = null, sealed: Boolean = true): ByteArray = ByteArrayOutputStream().also { out ->
        val seal = BackupZipSeal(out).takeIf { sealed }
        ZipOutputStream((seal ?: out).buffered()).use { zip ->
            if (sealed) zip.setComment("0".repeat(64))
            zip.putNextEntry(ZipEntry("manifest.json")); zip.write(manifest.encodeToByteArray()); zip.closeEntry()
            zip.putNextEntry(ZipEntry("complete")); zip.closeEntry()
            extra?.let { zip.putNextEntry(ZipEntry(it)); zip.closeEntry() }
            zip.finish(); zip.flush(); seal?.appendDigest()
        }
    }.toByteArray()

    private fun withLibraries(test: (Library, Library) -> Unit) {
        Library(folder.newFolder(), disk).use { source -> Library(folder.newFolder(), disk).use { target -> test(source, target) } }
    }

    private class Library(root: File, disk: BackupDisk) : AutoCloseable {
        val clips = Clips(File(root, "clips"))
        val journal = Journal(File(root, "jobs.sqlite"))
        val org = journal.organization
        val backup = LibraryBackup(clips, journal, disk = disk)
        fun save() = ByteArrayOutputStream().also { backup.save(it) }.toByteArray()
        fun restore(bytes: ByteArray, work: BackupWork = BackupWork()) = backup.restore({ bytes.inputStream() }, bytes.size.toLong(), work)

        fun clip(id: String = uuid(), title: String = "Invented recording", frames: Int = SAMPLE_RATE * 2,
                 date: Long = 1_754_000_000_000): Clip {
            val dir = File(clips.root, id).also { assertTrue(it.mkdir()) }
            val pcm = ByteArray(2 * frames) { (it % 5).toByte() }
            val original = wavHeader(frames.toLong()) + pcm
            File(dir, "original").writeBytes(original)
            File(dir, "mono16.pcm").writeBytes(pcm)
            val sha = MessageDigest.getInstance("SHA-256").digest(original).hex()
            File(dir, "receipt.json").writeText(JSONObject().put("title", title).put("name", "Invented.wav").put("frames", frames)
                .put("bytes", original.size).put("sha256", sha).put("createdAt", date).put("importSeconds", .75)
                .put("pipeline", "pts-pcm16-box-v1").toString())
            return requireNotNull(clips.get(id))
        }

        fun longClip(): Clip {
            val id = uuid()
            val dir = File(clips.root, id).also { assertTrue(it.mkdir()) }
            RandomAccessFile(File(dir, "mono16.pcm"), "rw").use { it.setLength(MAX_FRAMES * 2) }
            val wav = File(dir, "original")
            RandomAccessFile(wav, "rw").use { out ->
                out.write(wavHeader(MAX_FRAMES)); out.setLength(44 + MAX_FRAMES * 2)
            }
            val hash = MessageDigest.getInstance("SHA-256")
            wav.inputStream().use { input ->
                val buffer = ByteArray(BACKUP_BUFFER)
                while (true) {
                    val size = input.read(buffer)
                    if (size < 0) break
                    hash.update(buffer, 0, size)
                }
            }
            File(dir, "receipt.json").writeText(JSONObject().put("name", "Four invented hours.wav").put("frames", MAX_FRAMES)
                .put("bytes", wav.length()).put("sha256", hash.digest().hex()).put("importSeconds", .75).toString())
            return requireNotNull(clips.get(id))
        }

        fun longRun(clip: Clip, version: Int): Run {
            var run = journal.create(clip.id, clip.duration, ModelGuide.Base.id, "invented-$version")
            val windows = kotlin.math.ceil(clip.duration / OWNED).toInt()
            repeat(windows) { ordinal ->
                val window = Window.at(ordinal, clip.duration)
                val first = ordinal * 40_000 / windows
                val after = (ordinal + 1) * 40_000 / windows
                val step = (window.end - window.start) / (after - first)
                val words = (first until after).map { i ->
                    val start = window.start + (i - first) * step
                    Word("invented-$version-$i", start, start + step / 2)
                }
                val lines = listOf(Line(words.first().start, words.last().end, words.joinToString(" ") { it.word }, words, run.nextID))
                run = journal.commit(run, Stitched(lines, emptyList()), Decoded(lines), window, 1.0)
            }
            return run
        }

        fun oneLine(clip: Clip, text: String): Run {
            val run = journal.create(clip.id, clip.duration, ModelGuide.Base.id, "test")
            val line = Line(.1, .5, text, listOf(Word("Prima", .1, .2)))
            return journal.commit(run, Stitched(listOf(line), emptyList()), Decoded(listOf(line), "it"), Window.at(0, run.duration),
                2.0, WindowConditions(visible = true))
        }

        override fun close() = journal.close()
    }
}

private fun uuid() = UUID.randomUUID().toString()
