package org.amicoscript.phase0

import org.json.JSONObject
import java.io.InputStream
import java.net.URI
import java.util.UUID
import kotlin.math.abs

internal const val EXAMPLE_CLIP = "47b73e39-2bf3-4f07-9cb8-4bc729555218"
internal const val EXAMPLE_MODEL = "bundled-example"
internal const val EXAMPLE_ASSETS = "example"
internal const val EXAMPLE_MANIFEST = "$EXAMPLE_ASSETS/transcripts.json"

internal enum class ExampleOffer { Unavailable, Offered, Declined, Accepted }
internal sealed interface ExampleAnswer {
    data object Awaiting : ExampleAnswer
    data object Saving : ExampleAnswer
    data object Failed : ExampleAnswer
    data object Declined : ExampleAnswer
    data class Opening(val selection: Selection) : ExampleAnswer
    data object Answered : ExampleAnswer
}

internal fun isNewExampleInstall(firstInstall: Long, lastUpdate: Long, welcomed: Boolean) =
    firstInstall > 0 && firstInstall == lastUpdate && !welcomed

internal data class ExampleCredit(val author: String, val source: String, val license: String,
                                  val licenseLink: String?, val notice: String?)

internal data class ExampleAsset(val language: String, val title: String, val audio: String, val duration: Double,
                                 val lines: List<Line>, val speakers: SpeakerLabels, val credit: ExampleCredit) {
    fun checkDuration(decoded: Double) {
        require(abs(duration - decoded) <= 0.15 && lines.last().end <= decoded)
    }

    companion object {
        fun read(manifest: String): Map<String, ExampleAsset> = JSONObject(manifest).let { root ->
            require(root.keys().asSequence().toSet() == setOf("en", "it"))
            listOf("en", "it").associateWith { language -> parse(language, root.getJSONObject(language)) }
        }

        private fun parse(language: String, json: JSONObject): ExampleAsset {
            val title = json.getString("title").also { require(it.isNotBlank() && it.none(Char::isISOControl)) }
            val audio = json.getString("audio").also { require(it.matches(Regex("[a-zA-Z0-9_-]+\\.m4a"))) }
            val duration = json.getDouble("duration").also { require(it in 30.0..45.0) }
            val names = json.getJSONObject("speakers").let { people -> people.keys().asSequence().associateWith(people::getString) }
            require(names.size == 2 && names.keys.all { UUID.fromString(it).toString() == it })
            require(names.values.none(String::isBlank) && names.values.toSet().size == 2)
            val rows = json.getJSONArray("lines").list { it }
            val lines = rows.map { it.line() }
            require(lines.size in 4..24)
            var end = 0.0
            lines.forEachIndexed { index, line ->
                require(line.id == index && line.text.isNotBlank() && line.start >= end && line.start < line.end && line.end <= duration)
                end = line.end
                require(line.words.joinToString(" ") { it.word } == line.text)
                var wordEnd = line.start
                for (word in line.words) {
                    require(word.word.isNotBlank() && word.start >= wordEnd && word.start < word.end && word.end <= line.end)
                    wordEnd = word.end
                }
            }
            val assignments = lines.zip(rows).associate { (line, row) -> line.id to row.getString("speaker") }
            val voices = assignments.values.distinct()
            require(voices.toSet() == names.keys)
            val turns = lines.map { VoiceTurn(it.start, it.end, assignments.getValue(it.id)) }
            val credit = json.getJSONObject("credit").let {
                ExampleCredit(it.getString("author"), it.getString("source"), it.getString("license"),
                    it.optString("licenseLink").ifBlank { null }, it.optString("notice").ifBlank { null })
            }
            fun isHttps(link: String) = URI(link).let { it.scheme == "https" && it.host != null }
            require(credit.author.isNotBlank() && credit.license.isNotBlank() && isHttps(credit.source))
            require(credit.licenseLink?.let(::isHttps) != false)
            return ExampleAsset(language, title, "$EXAMPLE_ASSETS/$audio", duration, lines,
                SpeakerLabels(voices, turns, assignments, names, confirmed = true), credit)
        }
    }
}

/** A journal commit is the decision receipt. A committed, hidden clip can be exposed after a restart. */
internal class ExampleRecording(private val journal: Journal, private val open: (String) -> InputStream) {
    @Synchronized fun recover(clips: Clips) {
        clips.resolvePrepared(EXAMPLE_CLIP, committed = journal.exampleOffer() == ExampleOffer.Accepted)
    }

    @Synchronized fun canOffer() = journal.exampleOffer() == ExampleOffer.Offered

    @Synchronized fun decline() = journal.declineExample()

    @Synchronized fun accept(clips: Clips, language: String): Selection? {
        when (journal.exampleOffer()) {
            ExampleOffer.Accepted -> clips.resolvePrepared(EXAMPLE_CLIP, committed = true)
            ExampleOffer.Offered -> {
                val asset = ExampleAsset.read(open(EXAMPLE_MANIFEST).bufferedReader().use { it.readText() })
                    .getValue(if (language == "it") "it" else "en")
                // An earlier attempt may have stopped before its journal commit.
                clips.resolvePrepared(EXAMPLE_CLIP, committed = false)
                clips.importPrepared("${asset.title}.m4a", EXAMPLE_CLIP, prepare = { journal.acceptExample(it, asset) }) { open(asset.audio) }
            }
            else -> return null
        }
        val clip = clips.get(EXAMPLE_CLIP) ?: return null // It was already accepted and then deleted.
        val run = journal.runsFor(clip.id).firstOrNull(Run::isExample) ?: return null
        return Selection(clip.id, run.id)
    }
}
