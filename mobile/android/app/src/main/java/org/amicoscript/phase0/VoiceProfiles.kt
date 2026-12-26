package org.amicoscript.phase0

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/** Separate from the journal, under Android's no-backup directory; never part of a transcript or report. */
internal class VoiceProfiles(noBackup: File) {
    private val root = File(noBackup, "voice-profiles-v1")
    private val pending = File(root, ".pending")

    init {
        check(root.mkdirs() || root.isDirectory)
        if (pending.exists()) { check(pending.delete()); syncDir(root) }
    }

    @Synchronized fun roster(): List<VoiceProfile> = files().map { file ->
        read(file) { metadata, _ -> metadata }
    }.sortedBy { it.name.lowercase() }

    @Synchronized fun candidates(model: String): List<IdentityCandidate> = files().mapNotNull { file ->
        read(file) { metadata, input ->
            if (metadata.model != model) null else {
                val print = requireNotNull(VoicePrint.readFrom(input))
                check(input.read() == -1)
                IdentityCandidate(metadata, print)
            }
        }
    }

    @Synchronized fun enroll(name: String, model: String, evidence: IdentityEvidence): VoiceProfile {
        val clean = cleanName(name)
        val known = roster()
        require(known.size < 64 && known.none { it.name.equals(clean, ignoreCase = true) })
        val profile = VoiceProfile(UUID.randomUUID().toString(), clean, model)
        write(profile, evidence.centroid)
        return profile
    }

    @Synchronized fun rename(id: String, name: String) {
        val clean = cleanName(name)
        require(roster().none { it.id != id && it.name.equals(clean, ignoreCase = true) })
        read(path(id)) { metadata, input ->
            val print = requireNotNull(VoicePrint.readFrom(input))
            check(input.read() == -1)
            write(metadata.copy(name = clean), print)
        }
    }

    @Synchronized fun forget(id: String) {
        val file = path(id)
        // Clear an interrupted staging write before removing the durable copy.
        if (pending.exists()) check(pending.delete())
        if (file.exists()) check(file.delete())
        syncDir(root)
    }

    private fun files() = requireNotNull(root.listFiles()).filter { valid(it.name) }.sortedBy(File::getName)
    private fun path(id: String) = File(root, id.also { require(valid(it)) })
    private fun valid(id: String) = runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)
    private fun cleanName(name: String) = name.trim().replace(Regex("\\s+"), " ").also { require(it.length in 1..80) }

    private fun <T> read(file: File, use: (VoiceProfile, DataInputStream) -> T): T {
        check(file.length() in 1L..5000L)
        return DataInputStream(file.inputStream().buffered()).use { input ->
            check(input.readInt() == 1)
            val name = cleanName(input.readUTF())
            val model = input.readUTF()
            check(model.length in 1..160)
            use(VoiceProfile(file.name, name, model), input)
        }
    }

    private fun write(profile: VoiceProfile, print: VoicePrint) {
        require(profile.model.length in 1..160)
        try {
            FileOutputStream(pending).use { file ->
                val data = DataOutputStream(file)
                data.writeInt(1)
                data.writeUTF(profile.name)
                data.writeUTF(profile.model)
                print.writeTo(data)
                file.fd.sync()
            }
            pending.publish(path(profile.id))
        } finally {
            if (pending.exists()) { check(pending.delete()); syncDir(root) }
        }
    }
}
