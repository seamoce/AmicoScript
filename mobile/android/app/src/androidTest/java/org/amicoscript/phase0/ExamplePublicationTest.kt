package org.amicoscript.phase0

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExamplePublicationTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    @get:Rule val folder = TemporaryFolder(context.cacheDir)

    @Test fun journalCommitIsTheBoundaryAndAnAcceptedDeletionNeverReturns() {
        val db = folder.newFile("jobs.sqlite")
        val audio = folder.newFolder("clips")
        val assets = context.assets
        val asset = ExampleAsset.read(assets.open(EXAMPLE_MANIFEST).bufferedReader().use { it.readText() }).getValue("it")
        // Recreate both stores after each interruption, exactly where the file and database commits meet.
        Journal(db).use { journal ->
            journal.initializeExampleOffer(eligible = true)
            val clips = Clips(audio)
            assertThrows(InterruptedImport::class.java) {
                clips.importPrepared("${asset.title}.m4a", EXAMPLE_CLIP, prepare = { throw InterruptedImport() }) { assets.open(asset.audio) }
            }
            assertTrue(clips.list().isEmpty())
        }
        Journal(db).use { journal ->
            val clips = Clips(audio)
            val example = ExampleRecording(journal) { assets.open(it) }
            example.recover(clips)
            assertTrue(example.canOffer())
            assertTrue(journal.runsFor(EXAMPLE_CLIP).isEmpty())
            assertThrows(InterruptedImport::class.java) {
                clips.importPrepared("${asset.title}.m4a", EXAMPLE_CLIP, prepare = { staged ->
                    journal.acceptExample(staged, asset)
                    throw InterruptedImport()
                }) { assets.open(asset.audio) }
            }
            assertTrue(clips.list().isEmpty())
        }
        Journal(db).use { journal ->
            val clips = Clips(audio)
            val example = ExampleRecording(journal) { assets.open(it) }
            example.recover(clips)
            assertFalse(example.canOffer())
            val clip = clips.list().single()
            assertEquals(asset.title, clip.fileTitle)
            assertTrue(clips.waveform(clip).any { it > 0 })
            val run = journal.runsFor(clip.id).single()
            assertTrue(run.done && run.isExample)
            assertEquals(asset.lines, journal.lines(run.id))
            assertEquals(Selection(clip.id, run.id), example.accept(clips, "en"))
            clips.hideForRemoval(clip.id)
            journal.removeClip(clip.id)
            clips.eraseRemovedFiles(clip.id)
        }
        Journal(db).use { journal ->
            val clips = Clips(audio)
            val example = ExampleRecording(journal) { assets.open(it) }
            example.recover(clips)
            assertFalse(example.canOffer())
            assertNull(example.accept(clips, "it"))
            assertTrue(clips.list().isEmpty())
        }
    }

    @Test fun twoAcceptsReturnTheSameRecordingAndRun() = runBlocking {
        Journal(folder.newFile("jobs.sqlite")).use { journal ->
            journal.initializeExampleOffer(eligible = true)
            val clips = Clips(folder.newFolder("clips"))
            val example = ExampleRecording(journal) { context.assets.open(it) }
            val a = async(Dispatchers.IO) { example.accept(clips, "en") }
            val b = async(Dispatchers.IO) { example.accept(clips, "en") }
            val opened = requireNotNull(a.await())
            assertEquals(opened, b.await())
            assertEquals(opened.clip, clips.list().single().id)
            assertEquals(opened.run, journal.runsFor(EXAMPLE_CLIP).single().id)
        }
    }

    private class InterruptedImport : RuntimeException()
}
