package org.amicoscript.phase0

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal const val SPEAKER_MODEL = "speaker-labels"
internal const val READER_MODEL = "reader-notes"
/** The other packs work on a finished transcript. */
internal fun transcribes(key: String) = key != SPEAKER_MODEL && key != READER_MODEL

internal object SpeakerNative {
    init { System.loadLibrary("amico_speakers") }
    external fun process(segmentation: String, embedding: String, pcm: String?, frames: Long, count: Int): FloatArray
    external fun embed(model: String, pcm: String, frames: Long, ranges: LongArray): Array<FloatArray?>
}

internal fun Model.diarize(dir: File, clip: Clip?, count: Int? = null): List<VoiceTurn> {
    check(id == SPEAKER_MODEL)
    val segmentation = File(dir, files[0].name).path
    val embedding = File(dir, files[1].name).path
    // No PCM argument is the local model-preparation probe: run inference on ten seconds of zeroes.
    return voiceTurns(SpeakerNative.process(segmentation, embedding, clip?.pcm?.path, clip?.frames ?: 160_000L, count ?: -1))
}

private fun voiceTurns(flat: FloatArray): List<VoiceTurn> {
    return List(flat.size / 3) { i -> VoiceTurn(flat[i * 3].toDouble(), flat[i * 3 + 1].toDouble(), flat[i * 3 + 2].toInt().toString()) }
}

/** The same work as [diarize], in the process that [SpeakerPass.cancel] can end. */
internal suspend fun SpeakerPass.diarize(models: Models, clip: Clip, count: Int?): List<VoiceTurn> {
    val (segmentation, embedding) = models.speakerFiles()
    return voiceTurns(run(segmentation.path, embedding.path, clip.pcm.path, clip.frames, count ?: -1))
}

internal suspend fun runSpeakerPass(pass: SpeakerPass, models: Models, journal: Journal, clip: Clip, run: Run, checkActive: () -> Unit): SpeakerLabels {
    check(run.done && run.clip == clip.id)
    checkActive()
    val people = journal.people(clip.id)
    val turns = pass.diarize(models, clip, people?.let { it.size + 1 })
    checkActive()
    return journal.applySpeakerTurns(run, turns, people)
}

private fun VoiceTurn.json() = JSONObject().put("start", start).put("end", end).put("voice", voice)
private fun JSONObject.turn() = VoiceTurn(getDouble("start"), getDouble("end"), getString("voice"))
internal fun JSONArray.strings() = List(length(), ::getString)

internal fun SpeakerLabels.encode() = JSONObject()
    .put("voices", JSONArray(voices)).put("turns", JSONArray(turns.map { it.json() }))
    .put("assignments", JSONObject(assignments.mapKeys { it.key.toString() })).put("names", JSONObject(names))
    .put("confirmed", confirmed).put("merged", JSONArray(merged.toList()))
    .put("overrides", JSONArray(overrides.map { JSONObject().put("line", it.line).put("anchor", it.anchor.json()) })).toString()

internal fun decodeSpeakers(text: String): SpeakerLabels = JSONObject(text).run {
    val assignments = getJSONObject("assignments")
    val names = getJSONObject("names")
    SpeakerLabels(
        getJSONArray("voices").strings(), getJSONArray("turns").list { it.turn() },
        assignments.keys().asSequence().associate { it.toInt() to assignments.getString(it) },
        names.keys().asSequence().associateWith(names::getString), getBoolean("confirmed"),
        getJSONArray("overrides").list { VoiceOverride(it.getInt("line"), it.getJSONObject("anchor").turn()) },
        getJSONArray("merged").strings().toSet(),
    )
}
