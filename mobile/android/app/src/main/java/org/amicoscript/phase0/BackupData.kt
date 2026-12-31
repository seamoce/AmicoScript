package org.amicoscript.phase0

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream

private const val ROWS = 100_000
private const val CLIP_SECONDS = MAX_FRAMES.toDouble() / SAMPLE_RATE
private val shaText = Regex("[0-9a-f]{64}")

internal data class BackupClipData(val receipt: JSONObject, val modified: Long, val folder: String?, val tags: List<String>, val records: JSONObject) {
    val bytes get() = receipt.getLong("bytes")
    val frames get() = receipt.getLong("frames")
    val duration get() = frames.toDouble() / SAMPLE_RATE
    val sha get() = receipt.getString("sha256")

    fun json() = JSONObject().put("receipt", receipt).put("modified", modified).put("folder", folder ?: JSONObject.NULL)
        .put("tags", JSONArray(tags)).put("journal", records)

    companion object {
        fun read(input: InputStream, folders: Set<String>, active: () -> Unit): BackupClipData {
            val json = readBackupJson(input, active)
            val receipt = json.getJSONObject("receipt")
            // Construct a local receipt with only the fields this app uses. File paths are never read from JSON.
            val name = receipt.backupText("name", 4096)
            val sha = receipt.backupText("sha256", 64)
            backupCheck(name.isNotEmpty() && shaText.matches(sha))
            val frames = receipt.backupLong("frames", 1, MAX_FRAMES)
            val safe = JSONObject().put("name", name).put("sha256", sha).put("frames", frames)
                .put("bytes", receipt.backupLong("bytes", 1, BACKUP_ORIGINAL)).put("importSeconds", receipt.backupNumber("importSeconds"))
                .put("pipeline", receipt.backupText("pipeline", 256))
            if (receipt.has("createdAt")) safe.put("createdAt", receipt.backupLong("createdAt"))
            if (receipt.has("title")) safe.put("title", receipt.backupText("title", 4096))
            val folder = json.backupNullable("folder")
            backupCheck(folder == null || backupId(folder) in folders)
            val tags = json.getJSONArray("tags").backupTexts(10_000)
            // cleanTag can create a leading # from whitespace after the first #; keep exactly what is stored.
            backupCheck(tags.all { it.isNotEmpty() && it.length <= 4096 && cleanTag("!$it").drop(1) == it } && tags.distinct().size == tags.size)
            val records = json.getJSONObject("journal")
            validateBackupRows(records, frames.toDouble() / SAMPLE_RATE, null, active)
            return BackupClipData(safe, json.backupLong("modified"), folder, tags, records)
        }

        fun from(clip: Clip, places: LibraryOrganization, records: JSONObject): BackupClipData {
            val dir = requireNotNull(clip.source.parentFile)
            val receipt = JSONObject(File(dir, "receipt.json").readText())
            // Old receipts belong to the same pipeline, even if they did not label it yet.
            if (!receipt.has("pipeline")) receipt.put("pipeline", "pts-pcm16-box-v1")
            if (clip.title != null) receipt.put("title", clip.title) else receipt.remove("title")
            return BackupClipData(receipt, dir.lastModified(), places.folderOf[clip.id], places.tags(clip.id), records)
        }
    }
}

internal fun readBackupRun(input: InputStream, id: String, duration: Double, active: () -> Unit): JSONObject =
    readBackupJson(input, active).also { validateBackupRows(it, duration, id, active) }

private enum class Field { Id, Int, Real, Text, NullableText, Object, NullableObject, Array }
private data class Column(val name: String, val type: Field)

/** A versioned allowlist. Column names, table names and the owning clip are never taken from the archive. */
private enum class BackupTable(val table: String, val owner: String?, vararg val columns: Column) {
    Runs("runs", "clip", Column("id", Field.Id), Column("model", Field.Text), Column("revision", Field.Text), Column("version", Field.Int),
        Column("duration", Field.Real), Column("cursor", Field.Int), Column("nextID", Field.Int), Column("seconds", Field.Real), Column("requestedLanguage", Field.NullableText)),
    Windows("windows", null, Column("run", Field.Id), Column("ordinal", Field.Int), Column("payload", Field.Object)),
    Edits("edits", null, Column("run", Field.Id), Column("line", Field.Int), Column("text", Field.Text)),
    Reader("reader_notes", null, Column("run", Field.Id), Column("edit", Field.Int), Column("summary", Field.NullableObject), Column("title", Field.NullableText), Column("declined", Field.Int)),
    People("clip_people", "clip", Column("names", Field.Array)),
    Speakers("run_speakers", null, Column("run", Field.Id), Column("labels", Field.Object), Column("updated", Field.Int)),
    Moments("clip_moments", "clip", Column("id", Field.Id), Column("at", Field.Real), Column("bookmarked", Field.Int), Column("name", Field.NullableText),
        Column("note", Field.NullableText), Column("created", Field.Int), Column("updated", Field.Int));

    fun where() = if (owner == null) "run IN (SELECT id FROM runs WHERE clip=?)" else "$owner=?"

    companion object {
        fun forBackup(run: String?) = entries.filter { (it == People || it == Moments) == (run == null) }
    }
}

internal fun readBackupRows(db: SQLiteDatabase, clip: String, run: String?, active: () -> Unit): JSONObject = JSONObject().apply {
    var bytes = 0L
    for (spec in BackupTable.forBackup(run)) {
        val columns = spec.columns.joinToString(",") { it.name }
        val rows = JSONArray()
        val key = when {
            run == null -> "clip"
            spec == BackupTable.Runs -> "id"
            else -> "run"
        }
        val cursor = db.rawQuery("SELECT $columns FROM ${spec.table} WHERE $key=? ORDER BY rowid", arrayOf(run ?: clip))
        try {
            while (cursor.moveToNext()) {
                active()
                backupCheck(rows.length() < ROWS)
                val row = JSONObject().apply {
                    spec.columns.forEachIndexed { index, column -> put(column.name, cursor.backupValue(index, column.type)) }
                    if (spec == BackupTable.Windows) getJSONObject("payload").remove("conditions") // Old phone diagnostics.
                }
                bytes += row.toString().encodeToByteArray().size + 1
                backupCheck(bytes <= BACKUP_METADATA)
                rows.put(row)
            }
        } finally { cursor.close() }
        put(spec.table, rows)
    }
}

private fun Cursor.backupValue(index: Int, field: Field): Any = if (isNull(index)) JSONObject.NULL else when (field) {
    Field.Int -> getLong(index)
    Field.Real -> getDouble(index)
    Field.Object, Field.NullableObject -> JSONObject(getString(index))
    Field.Array -> JSONArray(getString(index))
    else -> getString(index)
}

internal fun insertBackupRows(db: SQLiteDatabase, clip: String, records: JSONObject, run: String?, active: () -> Unit) {
    if (run == null) for (spec in BackupTable.entries) {
        // Before inserting any part of a clip, reject even orphaned destination rows owned by this ID.
        db.rawQuery("SELECT 1 FROM ${spec.table} WHERE ${spec.where()} LIMIT 1", arrayOf(clip)).use { backupCheck(!it.moveToFirst()) }
    }
    if (run != null) for (spec in BackupTable.forBackup(run).filter { it.owner == null }) {
        db.rawQuery("SELECT 1 FROM ${spec.table} WHERE run=? LIMIT 1", arrayOf(run)).use { backupCheck(!it.moveToFirst()) }
    }
    for (spec in BackupTable.forBackup(run)) for (row in records.getJSONArray(spec.table).backupObjects(ROWS)) {
        active()
        db.insertOrThrow(spec.table, null, ContentValues().apply {
            spec.owner?.let { put(it, clip) }
            for ((name, type) in spec.columns) if (row.isNull(name)) putNull(name) else when (type) {
                Field.Int -> put(name, row.backupLong(name))
                Field.Real -> put(name, row.backupNumber(name))
                Field.Object, Field.NullableObject, Field.Array -> put(name, row.get(name).toString())
                else -> put(name, row.backupText(name))
            }
        })
        if (spec == BackupTable.Runs) {
            // This run was timed on another phone. Prevent olderPace() treating it as this phone's speed.
            db.execSQL("INSERT INTO run_pace(run,audio,seconds) VALUES (?,0,0)", arrayOf(row.backupText("id")))
        }
    }
}

private class BackupRun(val cursor: Int, val nextID: Int) {
    var windows = 0
    var lines = 0
    fun hasLine(id: Long) = id in 0 until nextID.toLong()
}

private fun validateBackupRows(records: JSONObject, duration: Double, expectedRun: String?, active: () -> Unit) {
    val runs = mutableMapOf<String, BackupRun>()
    val moments = mutableSetOf<String>()
    val uniqueRuns = mutableSetOf<String>()
    val edits = mutableSetOf<Pair<String, Long>>()
    for (spec in BackupTable.forBackup(expectedRun)) {
        uniqueRuns.clear()
        val rows = records.getJSONArray(spec.table).backupObjects(ROWS)
        if (spec == BackupTable.People) backupCheck(rows.size <= 1)
        if (spec == BackupTable.Runs) backupCheck(rows.size == 1)
        for (row in rows) {
            active()
            for ((name, type) in spec.columns) when (type) {
                Field.Id -> backupId(row.backupText(name, 36))
                Field.Int -> row.backupLong(name)
                Field.Real -> row.backupNumber(name)
                Field.Text -> backupSqlText(row.backupText(name))
                Field.NullableText -> row.backupNullable(name)?.let(::backupSqlText)
                Field.Object -> backupSqlText(row.getJSONObject(name).toString())
                Field.NullableObject -> if (row.get(name) != JSONObject.NULL) backupSqlText(row.getJSONObject(name).toString())
                Field.Array -> backupSqlText(row.getJSONArray(name).toString())
            }
            val runId = if (spec.owner == null) row.backupText("run") else null
            val run = runId?.let { runs[it] ?: throw InvalidBackup() }
            when (spec) {
                BackupTable.Runs -> {
                    val id = row.backupText("id")
                    backupCheck(id == expectedRun)
                    val cursor = row.backupLong("cursor", max = ROWS.toLong()).toInt()
                    val nextId = row.backupLong("nextID", max = ROWS.toLong()).toInt()
                    val runDuration = row.backupNumber("duration", CLIP_SECONDS)
                    row.backupLong("version", 1, Int.MAX_VALUE.toLong())
                    backupCheck(runDuration == duration && duration > 0)
                    backupCheck(cursor <= kotlin.math.ceil(duration / OWNED).toInt() && runs.put(id, BackupRun(cursor, nextId)) == null)
                }
                BackupTable.Windows -> {
                    val owner = requireNotNull(run)
                    backupCheck(row.backupLong("ordinal") == owner.windows.toLong() && owner.windows < owner.cursor)
                    val payload = row.getJSONObject("payload")
                    backupCheck(payload.backupLong("ordinal") == owner.windows.toLong())
                    payload.remove("conditions")
                    verifySpan(payload, "ownedStart", "ownedEnd", duration)
                    verifySpan(payload, "readStart", "readEnd", duration)
                    payload.backupNumber("processingSeconds")
                    payload.backupNullable("language", 256)
                    for (line in payload.getJSONArray("segments").backupObjects(ROWS)) {
                        backupCheck(line.backupLong("id") == owner.lines.toLong() && owner.lines < owner.nextID)
                        line.backupText("text")
                        verifySpan(line, "start", "end", duration)
                        if (line.has("words")) verifyWords(line.getJSONArray("words"), duration)
                        owner.lines++
                    }
                    verifyWords(payload.getJSONArray("deferred"), duration)
                    owner.windows++
                }
                BackupTable.Edits -> {
                    val line = row.backupLong("line")
                    backupCheck(requireNotNull(run).hasLine(line) && edits.add(requireNotNull(runId) to line))
                }
                BackupTable.Reader -> {
                    row.backupLong("declined", max = 1)
                    backupCheck(uniqueRuns.add(requireNotNull(runId)))
                    if (row.get("summary") != JSONObject.NULL) {
                        val points = row.getJSONObject("summary")
                        val kinds = if (points.has("kinds")) points.getJSONObject("kinds") else JSONObject()
                        for (summary in listOf(points) + kinds.keys().asSequence().map(kinds::getJSONObject)) {
                            summary.backupBool("partial")
                            for (point in summary.getJSONArray("points").backupObjects(ROWS)) {
                                point.backupText("text"); point.backupBool("excerpt"); point.backupNumber("start", duration)
                                // A last line can end just past the last frame.
                                if (point.has("end")) point.backupNumber("end", duration + 1)
                                if (point.has("firm")) point.backupBool("firm")
                                backupCheck(requireNotNull(run).hasLine(point.backupLong("line")))
                            }
                        }
                    }
                }
                BackupTable.People -> row.getJSONArray("names").backupTexts(ROWS)
                BackupTable.Speakers -> {
                    backupCheck(uniqueRuns.add(requireNotNull(runId)))
                    verifySpeakers(row.getJSONObject("labels"), requireNotNull(run), duration)
                }
                BackupTable.Moments -> {
                    backupCheck(moments.add(row.backupText("id")))
                    row.backupLong("bookmarked", max = 1)
                    // Playback time is rounded to milliseconds; a final bookmark can be just past the last frame.
                    row.backupNumber("at", duration + 1)
                }
            }
        }
    }
    backupCheck(runs.values.all { it.windows == it.cursor && it.lines == it.nextID })
}

private fun backupSqlText(text: String) = backupCheck(text.encodeToByteArray().size <= 1_000_000)

private fun verifySpan(json: JSONObject, start: String, end: String, duration: Double) =
    backupCheck(json.backupNumber(start, duration) <= json.backupNumber(end, duration))

private fun verifyWords(words: JSONArray, duration: Double) {
    for (word in words.backupObjects(ROWS)) {
        word.backupText("word")
        verifySpan(word, "start", "end", duration)
    }
}

private fun verifySpeakers(labels: JSONObject, run: BackupRun, duration: Double) {
    labels.backupBool("confirmed")
    val voices = labels.getJSONArray("voices").backupTexts(ROWS).map(::backupId).toSet()
    labels.getJSONArray("merged").backupTexts(ROWS).forEach(::backupId)
    fun turn(turn: JSONObject) {
        backupCheck(turn.backupText("voice") in voices)
        verifySpan(turn, "start", "end", duration + 1)
    }
    labels.getJSONArray("turns").backupObjects(ROWS).forEach(::turn)
    labels.getJSONObject("assignments").let { assignments -> assignments.keys().forEach { line ->
        backupCheck(run.hasLine(line.toLongOrNull() ?: -1) && assignments.backupText(line) in voices)
    } }
    labels.getJSONObject("names").let { names -> names.keys().forEach { voice ->
        backupCheck(voice in voices)
        names.backupText(voice)
    } }
    for (override in labels.getJSONArray("overrides").backupObjects(ROWS)) {
        backupCheck(run.hasLine(override.backupLong("line")))
        turn(override.getJSONObject("anchor"))
    }
}
