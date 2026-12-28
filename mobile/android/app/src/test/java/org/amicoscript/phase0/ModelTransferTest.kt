package org.amicoscript.phase0

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

class ModelTransferTest {
    @get:Rule val temp = TemporaryFolder()
    private val weights = "model weights".encodeToByteArray()
    private val artifact = Artifact("folder/weights", weights.size.toLong(),
        MessageDigest.getInstance("SHA-256").digest(weights).hex(), null, null)
    private val split = 5
    private val tail get() = weights.copyOfRange(split, weights.size).inputStream()
    private val correctRange get() = "bytes $split-${weights.lastIndex}/${weights.size}"

    private fun receive(file: File, source: RangeSource) = receiveArtifact(file, artifact, "catalog URL", source, {}, {}, {})
    private fun interrupted() = RangeSource { _, offset, _, reply ->
        assertEquals(0L, offset)
        reply(TransferResponse(200, null, object : InputStream() {
            private var sent = false
            override fun read(): Int = error("Expected a buffered read")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (sent) throw IOException("Connection lost")
                sent = true
                weights.copyInto(b, off, endIndex = split)
                return split
            }
        }))
    }

    @Test fun resumesFromDiskAfterAnInterruptedStream() {
        val file = File(temp.root, artifact.name)
        assertThrows(IOException::class.java) { receive(file, interrupted()) }
        assertArrayEquals(weights.copyOf(split), file.readBytes())
        receive(file) { _, offset, _, reply ->
            assertEquals(split.toLong(), offset)
            reply(TransferResponse(206, correctRange, tail))
        }
        assertArrayEquals(weights, file.readBytes())
        receive(file) { _, _, _, _ -> error("A complete file is verified without another request") }
    }

    @Test fun fullResponseToRangeReplacesTheOldPrefix() {
        val file = temp.newFile().apply { writeText("xxxxx") }
        receive(file) { _, offset, _, reply ->
            assertEquals(split.toLong(), offset)
            reply(TransferResponse(200, null, weights.inputStream()))
        }
        assertArrayEquals(weights, file.readBytes())
    }

    @Test fun wrongRangeDoesNotAppendOrDiscardTheValidPrefix() {
        val prefix = weights.copyOf(split)
        val file = temp.newFile().apply { writeBytes(prefix) }
        for (range in listOf(null, "bytes 4-${weights.lastIndex}/${weights.size}", "bytes $split-${weights.lastIndex}/99")) {
            assertThrows(IOException::class.java) {
                receive(file) { _, _, _, reply -> reply(TransferResponse(206, range, tail)) }
            }
            assertArrayEquals(prefix, file.readBytes())
        }
    }

    @Test fun corruptResumedPrefixFailsFullHashAndDeletesThatFile() {
        val file = temp.newFile().apply { writeText("xxxxx") }
        val other = temp.newFile().apply { writeText("keep") }
        assertThrows(InvalidWeights::class.java) {
            receive(file) { _, _, _, reply -> reply(TransferResponse(206, correctRange, tail)) }
        }
        assertFalse(file.exists())
        assertTrue(other.exists())
    }

    @Test fun transferFailureKeepsTheStageButExplicitCancelErasesIt() {
        val stage = temp.newFolder(partialName("cohere", "adapter-v1:revision"))
        val file = File(stage, artifact.name)
        assertThrows(IOException::class.java) { receive(file, interrupted()) }
        assertTrue(stage.isDirectory)
        assertEquals(split.toLong(), partialBytes(file, artifact))
        assertTrue(discardPartial(stage))
        assertFalse(stage.exists())
    }

    @Test fun stageCleanupRetainsOnlyCurrentCatalogRevisions() {
        val current = partialName("cohere", "adapter-v2:revision")
        val samePinOldAdapter = temp.newFolder(partialName("cohere", "adapter-v1:revision"))
        val oldPin = temp.newFolder(partialName("cohere", "adapter-v2:old-pin"))
        val otherModel = temp.newFolder(partialName("parakeet", "adapter-v2:revision"))
        val zip = temp.newFolder(".stage-cohere")
        val staged = temp.newFolder(current)
        val copy = temp.newFolder("cohere-ready")
        assertTrue(cleanModelStages(temp.root, setOf(current)))
        assertFalse(samePinOldAdapter.exists())
        assertFalse(oldPin.exists())
        assertFalse(otherModel.exists())
        assertFalse(zip.exists())
        assertTrue(staged.exists())
        assertTrue(copy.exists())
    }
}
