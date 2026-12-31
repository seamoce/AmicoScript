package org.amicoscript.phase0

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal fun Word.json() = JSONObject().put("word", word).put("start", start).put("end", end)
internal fun Line.json() = JSONObject().put("id", id).put("text", text).put("start", start).put("end", end).apply {
    if (words.isNotEmpty()) put("words", JSONArray(words.map(Word::json)))
}
internal fun WindowConditions.json() = JSONObject().apply {
    visible?.let { put("visible", it) }; screenOn?.let { put("screenOn", it) }; allowedCpus?.let { put("allowedCpus", it) }
    thermal?.let { put("thermal", it) }; plugged?.let { put("plugged", it) }
}
internal fun <T> JSONArray.list(f: (JSONObject) -> T): List<T> = List(length()) { f(getJSONObject(it)) }
internal fun JSONObject.word() = Word(getString("word"), getDouble("start"), getDouble("end"))
internal fun JSONObject.line() = Line(getDouble("start"), getDouble("end"), getString("text"), optJSONArray("words")?.list { it.word() }.orEmpty(), getInt("id"))

internal data class Run(val id: String, val clip: String, val model: String, val revision: String, val version: Int,
                        val duration: Double, val cursor: Int, val nextID: Int, val processingSeconds: Double,
                        val requestedLanguage: String? = null) {
    val completedSeconds get() = minOf(duration, cursor * OWNED.toDouble())
    val done get() = completedSeconds >= duration
    val isExample get() = model == EXAMPLE_MODEL
}

internal data class ReaderNotes(val edit: Long = 0, val summaries: Map<SummaryKind, SummaryNotes> = emptyMap(), val title: String? = null,
                                val summaryDeclined: Boolean = false)

/** A checkpoint row and its cursor advance in one SQLite transaction. No service callback is needed for recovery. */
internal class Journal(private val file: File) : AutoCloseable {
    private val db = SQLiteDatabase.openDatabase(file, SQLiteDatabase.OpenParams.Builder()
        .addOpenFlags(SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING)
        .setSynchronousMode("FULL").build())
    init {
        db.beginTransaction()
        try {
            db.execSQL("CREATE TABLE IF NOT EXISTS runs(id TEXT PRIMARY KEY, clip TEXT NOT NULL, model TEXT NOT NULL, revision TEXT NOT NULL, version INTEGER NOT NULL, duration REAL NOT NULL, cursor INTEGER NOT NULL DEFAULT 0, nextID INTEGER NOT NULL DEFAULT 0, seconds REAL NOT NULL DEFAULT 0, requestedLanguage TEXT)")
            // This journal had no schema version. A missing column identifies the old runs; NULL means automatic.
            val hasLanguage = db.rawQuery("PRAGMA table_info(runs)", null).use { cursor ->
                val name = cursor.getColumnIndexOrThrow("name")
                generateSequence { if (cursor.moveToNext()) cursor.getString(name) else null }.any { it == "requestedLanguage" }
            }
            if (!hasLanguage) db.execSQL("ALTER TABLE runs ADD COLUMN requestedLanguage TEXT")
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        db.execSQL("CREATE TABLE IF NOT EXISTS windows(run TEXT NOT NULL, ordinal INTEGER NOT NULL, payload TEXT NOT NULL, PRIMARY KEY(run,ordinal))")
        db.execSQL("CREATE TABLE IF NOT EXISTS attempts(id TEXT PRIMARY KEY, run TEXT NOT NULL, payload TEXT NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS edits(run TEXT NOT NULL, line INTEGER NOT NULL, text TEXT NOT NULL, PRIMARY KEY(run,line))")
        db.execSQL("CREATE TABLE IF NOT EXISTS reader_notes(run TEXT PRIMARY KEY, edit INTEGER NOT NULL DEFAULT 0, summary TEXT, title TEXT, declined INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE IF NOT EXISTS clip_people(clip TEXT PRIMARY KEY NOT NULL, names TEXT NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS run_speakers(run TEXT PRIMARY KEY NOT NULL, labels TEXT NOT NULL, updated INTEGER NOT NULL)")
        // Transcripts whose language notice was closed. Not in backups: on another phone it may show once more.
        db.execSQL("CREATE TABLE IF NOT EXISTS language_notice_closed(run TEXT PRIMARY KEY NOT NULL)")
        // Totals of the windows processed with the app visible. Runs from before this table get theirs on first read.
        db.execSQL("CREATE TABLE IF NOT EXISTS run_pace(run TEXT PRIMARY KEY NOT NULL, audio REAL NOT NULL, seconds REAL NOT NULL)")
        // Bookmarks and notes belong to the clip, by audio time, so a new run or a correction keeps them.
        db.execSQL("CREATE TABLE IF NOT EXISTS clip_moments(id TEXT PRIMARY KEY NOT NULL, clip TEXT NOT NULL, at REAL NOT NULL, bookmarked INTEGER NOT NULL, name TEXT, note TEXT, created INTEGER NOT NULL, updated INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX IF NOT EXISTS clip_moments_by_clip ON clip_moments(clip, at)")
        // A local crash receipt for publishing a restore. It is not part of the backup format.
        db.execSQL("CREATE TABLE IF NOT EXISTS library_restore_commit(token TEXT PRIMARY KEY NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS example_offer(id INTEGER PRIMARY KEY CHECK(id=1), state TEXT NOT NULL)")
    }
    val organization = Organization(db)

    fun create(clip: String, duration: Double, model: String, revision: String, requestedLanguage: String? = null): Run {
        require(duration.isFinite() && duration > 0)
        require(model != EXAMPLE_MODEL && requestedLanguage == spokenLanguageFor(model, requestedLanguage))
        return newRun(clip, duration, model, revision, requestedLanguage)
    }

    private fun newRun(clip: String, duration: Double, model: String, revision: String, requestedLanguage: String?): Run {
        val id = UUID.randomUUID().toString()
        db.insertOrThrow("runs", null, ContentValues().apply {
            put("id", id); put("clip", clip); put("model", model); put("revision", revision)
            put("version", CHECKPOINT_VERSION); put("duration", duration); put("requestedLanguage", requestedLanguage)
        })
        return requireNotNull(run(id))
    }

    fun run(id: String): Run? = runs("id = ?", id).firstOrNull()
    fun runsFor(clip: String): List<Run> = runs("clip = ?", clip)
    fun latestTranscriptionRun(): Run? = runs("model <> ?", EXAMPLE_MODEL, " LIMIT 1").firstOrNull()

    fun initializeExampleOffer(eligible: Boolean) = db.execSQL("INSERT OR IGNORE INTO example_offer VALUES(1,?)",
        arrayOf((if (eligible) ExampleOffer.Offered else ExampleOffer.Unavailable).name))

    fun exampleOffer(): ExampleOffer = db.rawQuery("SELECT state FROM example_offer WHERE id=1", null).use {
        if (it.moveToFirst()) ExampleOffer.valueOf(it.getString(0)) else ExampleOffer.Unavailable
    }

    fun declineExample() = answerExample(ExampleOffer.Declined)

    private fun answerExample(answer: ExampleOffer): Boolean = db.update("example_offer",
        ContentValues().apply { put("state", answer.name) }, "id=1 AND state=?", arrayOf(ExampleOffer.Offered.name)) == 1

    /** The example doesn't run a decoder. Its checkpoints, speakers and decision commit together. */
    fun acceptExample(clip: Clip, asset: ExampleAsset) {
        require(clip.id == EXAMPLE_CLIP)
        asset.checkDuration(clip.duration)
        db.beginTransaction()
        try {
            check(answerExample(ExampleOffer.Accepted))
            var run = newRun(clip.id, clip.duration, EXAMPLE_MODEL, "", null)
            while (!run.done) {
                val window = Window.at(run.cursor, run.duration)
                val lines = asset.lines.filter { it.start >= window.start && it.start < window.end }
                run = commit(run, Stitched(lines, emptyList()), Decoded(lines, asset.language), window, seconds = 0.0)
            }
            saveSpeakers(run.id, asset.speakers)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /**
     * The latest completed run with speech from the same model setup on this device, counting only windows processed with the app visible.
     * Background work can be throttled. The bundled audio isn't used as a sample, even if transcribed again.
     */
    fun transcriptionPace(model: Model): TranscriptionPace? = db.rawQuery(
        """SELECT runs.id,run_pace.audio,run_pace.seconds FROM runs LEFT JOIN run_pace ON run_pace.run=runs.id
            WHERE clip<>? AND model=? AND revision=? AND version=? AND cursor * $OWNED >= duration AND nextID>0 AND runs.seconds>0
            AND (run_pace.audio IS NULL OR run_pace.audio>0) ORDER BY runs.rowid DESC LIMIT 1""",
        arrayOf(EXAMPLE_CLIP, model.id, model.revision, CHECKPOINT_VERSION.toString())
    ).use {
        if (!it.moveToFirst()) null
        else if (it.isNull(1)) olderPace(it.getString(0))
        else TranscriptionPace(it.getDouble(1), it.getDouble(2))
    }

    /** Saved after the first read, because it has to parse the whole transcript. */
    private fun olderPace(run: String): TranscriptionPace? {
        val pace = unthrottledPace(checkpoints(run).map {
            WindowPace(it.getDouble("ownedEnd") - it.getDouble("ownedStart"), it.getDouble("processingSeconds"), it.getJSONArray("segments").length() > 0)
        }) ?: return null
        db.execSQL("INSERT OR IGNORE INTO run_pace SELECT id,?,? FROM runs WHERE id=?", arrayOf<Any>(pace.audioSeconds, pace.processingSeconds, run))
        return pace
    }

    private fun runs(where: String, arg: String?, limit: String = "") = db.rawQuery(
        "SELECT id,clip,model,revision,version,duration,cursor,nextID,seconds,requestedLanguage FROM runs WHERE $where ORDER BY rowid DESC$limit", arg?.let { arrayOf(it) }
    ).use { c -> buildList {
        while (c.moveToNext()) add(Run(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getInt(4), c.getDouble(5), c.getInt(6), c.getInt(7), c.getDouble(8), c.getString(9)))
    } }

    fun checkpoints(run: String): List<JSONObject> = db.rawQuery("SELECT payload FROM windows WHERE run=? ORDER BY ordinal", arrayOf(run)).use { c ->
        buildList { while (c.moveToNext()) add(JSONObject(c.getString(0))) }
    }
    private fun originalLines(run: String) = checkpoints(run).flatMap { it.getJSONArray("segments").list { row -> row.line() } }
    /** Null when there is nothing to say, or the user closed the notice. */
    fun uncoveredLanguage(run: Run): UncoveredLanguage? {
        if (!run.done || run.model != ModelGuide.Tiny.id) return null
        if (db.rawQuery("SELECT 1 FROM language_notice_closed WHERE run=?", arrayOf(run.id)).use { it.moveToFirst() }) return null
        return uncoveredLanguage(checkpoints(run.id).mapNotNull { it.optJSONObject("voice")?.let { voice -> runCatching { HeardVoice.of(voice) }.getOrNull() } }.reduceOrNull(HeardVoice::plus))
    }
    fun closeLanguageNotice(run: String) = db.execSQL("INSERT OR IGNORE INTO language_notice_closed VALUES (?)", arrayOf(run))
    private fun edits(run: String): Map<Int, String> = db.rawQuery("SELECT line,text FROM edits WHERE run=?", arrayOf(run)).use { c ->
        buildMap { while (c.moveToNext()) put(c.getInt(0), c.getString(1)) }
    }
    /** Word times no longer match corrected text, so they are dropped from the result. */
    private fun Line.with(edits: Map<Int, String>) = edits[id]?.let { copy(text = it, words = emptyList(), edited = true) } ?: this

    /** The transcript as read, searched and exported. Benchmarks use [checkpoints], which corrections never change. */
    fun lines(run: String): List<Line> = edits(run).let { edits -> originalLines(run).map { it.with(edits) } }

    fun people(clip: String): List<String>? = db.rawQuery("SELECT names FROM clip_people WHERE clip=?", arrayOf(clip)).use {
        if (it.moveToFirst()) JSONArray(it.getString(0)).strings() else null
    }

    fun savePeople(clip: String, names: List<String>) = db.execSQL("INSERT OR REPLACE INTO clip_people VALUES (?,?)",
        arrayOf(clip, JSONArray(names).toString()))

    fun speakers(run: String): SpeakerLabels? = db.rawQuery("SELECT labels FROM run_speakers WHERE run=?", arrayOf(run)).use {
        if (it.moveToFirst()) decodeSpeakers(it.getString(0)) else null
    }

    fun saveSpeakers(run: String, labels: SpeakerLabels) = db.execSQL("INSERT OR REPLACE INTO run_speakers VALUES (?,?,?)",
        arrayOf<Any>(run, labels.encode(), System.currentTimeMillis()))

    fun applySpeakerTurns(run: Run, turns: List<VoiceTurn>, people: List<String>?): SpeakerLabels {
        db.beginTransaction()
        try {
            val source = db.rawQuery("""SELECT run,labels FROM run_speakers JOIN runs ON runs.id=run
                WHERE runs.clip=? ORDER BY (run=?) DESC, updated DESC""", arrayOf(run.clip, run.id)).use { cursor ->
                var previous: Pair<String, SpeakerLabels>? = null
                while (cursor.moveToNext()) {
                    val candidate = decodeSpeakers(cursor.getString(1))
                    if (candidate.voices.isNotEmpty()) { previous = cursor.getString(0) to candidate; break }
                }
                previous
            }
            val same = source?.first == run.id
            val labels = SpeakerLabels.build(turns, originalLines(run.id), people, source?.second, same)
                ?: source?.second?.takeIf { same } ?: SpeakerLabels()
            saveSpeakers(run.id, labels)
            db.setTransactionSuccessful()
            return labels
        } finally { db.endTransaction() }
    }

    /** Every bookmark and note of a recording, in time order. */
    fun moments(clip: String): List<Moment> = db.rawQuery(
        "SELECT id,clip,at,bookmarked,name,note,created,updated FROM clip_moments WHERE clip=? ORDER BY at, created", arrayOf(clip)
    ).use { c -> buildList {
        while (c.moveToNext()) add(Moment(c.getString(0), c.getString(1), c.getDouble(2), c.getInt(3) != 0,
            c.getString(4), c.getString(5), c.getLong(6), c.getLong(7)))
    } }

    /** Insert or update a moment. One with no bookmark and no note left is deleted; then the result is null. */
    fun saveMoment(moment: Moment): Moment? {
        val clean = moment.normalized().copy(updated = System.currentTimeMillis())
        if (clean.isEmpty) { db.delete("clip_moments", "id=?", arrayOf(clean.id)); return null }
        check(db.insertWithOnConflict("clip_moments", null, ContentValues().apply {
            put("id", clean.id); put("clip", clean.clip); put("at", clean.at); put("bookmarked", if (clean.bookmarked) 1 else 0)
            put("name", clean.name); put("note", clean.note); put("created", clean.created); put("updated", clean.updated)
        }, SQLiteDatabase.CONFLICT_REPLACE) != -1L)
        return clean
    }

    /** Null, or the original words, restores the line. */
    fun correct(run: String, line: Int, text: String?) {
        val clean = text?.trim()
        require(clean == null || clean.isNotEmpty())
        db.beginTransaction()
        try {
            val original = originalLines(run).first { it.id == line }
            val replacement = clean?.takeUnless { it == original.text.trim() }
            if (replacement != edits(run)[line]) {
                if (replacement == null) db.delete("edits", "run=? AND line=?", arrayOf(run, line.toString()))
                else check(db.insertWithOnConflict("edits", null, ContentValues().apply { put("run", run); put("line", line); put("text", replacement) },
                    SQLiteDatabase.CONFLICT_REPLACE) != -1L)
                ensureNotesRow(run)
                db.execSQL("UPDATE reader_notes SET edit=edit+1, summary=NULL, title=NULL, declined=0 WHERE run=?", arrayOf(run))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun readerNotes(run: String): ReaderNotes = db.rawQuery("SELECT edit,summary,title,declined FROM reader_notes WHERE run=?", arrayOf(run)).use { c ->
        if (!c.moveToFirst()) return ReaderNotes()
        ReaderNotes(c.getLong(0), c.getString(1)?.let { summaries(JSONObject(it)) }.orEmpty(), c.getString(2), c.getInt(3) != 0)
    }

    // The key points are where they were before the other kinds existed, so older rows and backups still read.
    private fun summaries(json: JSONObject): Map<SummaryKind, SummaryNotes> = buildMap {
        json.summary().takeIf { it.points.isNotEmpty() }?.let { put(SummaryKind.Points, it) }
        val kinds = json.optJSONObject("kinds") ?: return@buildMap
        for (kind in SummaryKind.entries) kinds.optJSONObject(kind.name)?.let { put(kind, it.summary()) }
    }
    private fun JSONObject.summary() = SummaryNotes(getJSONArray("points").list { point ->
        SummaryPoint(point.getString("text"), point.getInt("line"), point.getDouble("start"), point.getBoolean("excerpt"),
            if (point.has("end")) point.getDouble("end") else null, point.optBoolean("firm"))
    }, getBoolean("partial"))
    private fun SummaryNotes.json() = JSONObject().put("partial", partial).put("points", JSONArray(points.map { point ->
        JSONObject().put("text", point.text).put("line", point.line).put("start", point.start).put("excerpt", point.excerpt).apply {
            point.end?.let { put("end", it) }
            if (point.firm) put("firm", true)
        }
    }))

    /** Adds to the kinds already saved. Only a list of tasks can be empty: there may be nothing to do. */
    fun saveSummaries(run: String, edit: Long, made: Map<SummaryKind, SummaryNotes>): Boolean {
        require(made.isNotEmpty() && made.all { (kind, notes) -> kind == SummaryKind.Tasks || notes.points.isNotEmpty() })
        val all = readerNotes(run).summaries + made
        val json = (all[SummaryKind.Points] ?: SummaryNotes(emptyList(), partial = false)).json()
            .put("kinds", JSONObject().apply { for ((kind, notes) in all) if (kind != SummaryKind.Points) put(kind.name, notes.json()) })
        return writeNotes(run, edit, ContentValues().apply { put("declined", 0); put("summary", json.toString()) })
    }

    fun declineSummary(run: String, edit: Long) = writeNotes(run, edit, ContentValues().apply { put("declined", 1) })
    fun saveSuggestedTitle(run: String, edit: Long, title: String?) = writeNotes(run, edit, ContentValues().apply {
        if (title == null) putNull("title") else put("title", title)
    })

    private fun ensureNotesRow(run: String) = db.execSQL("INSERT OR IGNORE INTO reader_notes(run) VALUES(?)", arrayOf(run))

    private fun writeNotes(run: String, edit: Long, values: ContentValues): Boolean {
        db.beginTransaction()
        try {
            if (run(run)?.done != true) return false
            ensureNotesRow(run)
            val saved = db.update("reader_notes", values, "run=? AND edit=?", arrayOf(run, edit.toString())) == 1
            db.setTransactionSuccessful()
            return saved
        } finally { db.endTransaction() }
    }

    /** Read incrementally for library previews and search, without loading every transcript into memory. */
    fun firstLine(run: String, accepts: (String) -> Boolean = { it.isNotBlank() }, checkActive: () -> Unit = {}): Line? =
        db.rawQuery("SELECT payload FROM windows WHERE run=? ORDER BY ordinal", arrayOf(run)).use { cursor ->
            val edits = edits(run)
            while (cursor.moveToNext()) {
                checkActive()
                val segments = JSONObject(cursor.getString(0)).getJSONArray("segments")
                for (i in 0 until segments.length()) {
                    val segment = segments.getJSONObject(i)
                    if (accepts(edits[segment.getInt("id")] ?: segment.getString("text"))) return@use segment.line().with(edits)
                }
            }
            null
        }

    fun seam(run: Run, after: Double): Seam {
        // A rescued word can start just left of its checkpoint; keep the two most recent commits.
        val previous = db.rawQuery("SELECT payload FROM windows WHERE run=? AND ordinal>=? AND ordinal<? ORDER BY ordinal",
            arrayOf(run.id, (run.cursor - 2).toString(), run.cursor.toString())).use { c ->
            buildList { while (c.moveToNext()) add(JSONObject(c.getString(0))) }
        }
        return Seam(previous.flatMap { it.getJSONArray("segments").list { line -> line.line() }.flatMap(Line::words) }.filter { it.end >= after },
            previous.lastOrNull()?.getJSONArray("deferred")?.list { it.word() }.orEmpty())
    }

    fun commit(expected: Run, stitched: Stitched, decoded: Decoded, window: Window, seconds: Double,
               conditions: WindowConditions? = null): Run {
        check(expected.version == CHECKPOINT_VERSION && !expected.done)
        check(window == Window.at(expected.cursor, expected.duration))
        val payload = JSONObject().put("ordinal", expected.cursor).put("ownedStart", window.start).put("ownedEnd", window.end)
            .put("readStart", window.readStart).put("readEnd", window.readEnd).put("processingSeconds", seconds)
            .put("language", decoded.language ?: JSONObject.NULL).put("segments", JSONArray(stitched.lines.map(Line::json)))
            .put("deferred", JSONArray(stitched.deferred.map(Word::json)))
        heardVoice(decoded.heard, window)?.let { payload.put("voice", it.json()) }
        conditions?.let { payload.put("conditions", it.json()) }
        db.beginTransaction()
        try {
            val advanced = db.update("runs", ContentValues().apply {
                put("cursor", expected.cursor + 1); put("nextID", expected.nextID + stitched.lines.size)
                put("seconds", expected.processingSeconds + seconds)
            }, "id=? AND cursor=? AND version=? AND revision=?", arrayOf(expected.id, expected.cursor.toString(), expected.version.toString(), expected.revision))
            check(advanced == 1) { "stale checkpoint" }
            db.insertOrThrow("windows", null, ContentValues().apply {
                put("run", expected.id); put("ordinal", expected.cursor); put("payload", payload.toString())
            })
            conditions?.visible?.let { visible ->
                val counted = visible && stitched.lines.isNotEmpty()
                db.execSQL("INSERT OR IGNORE INTO run_pace VALUES (?,0,0)", arrayOf(expected.id))
                if (counted) db.execSQL("UPDATE run_pace SET audio=audio+?, seconds=seconds+? WHERE run=?",
                    arrayOf<Any>(window.end - window.start, seconds, expected.id))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        return requireNotNull(run(expected.id))
    }

    fun attempt(run: String, id: String, payload: JSONObject) {
        check(db.insertWithOnConflict("attempts", null, ContentValues().apply {
            put("id", id); put("run", run); put("payload", payload.toString())
        }, SQLiteDatabase.CONFLICT_REPLACE) != -1L)
    }

    fun attempts(run: String): List<JSONObject> = db.rawQuery("SELECT payload FROM attempts WHERE run=? ORDER BY rowid", arrayOf(run)).use { c ->
        buildList { while (c.moveToNext()) add(JSONObject(c.getString(0))) }
    }
    fun removeClip(clip: String) {
        db.beginTransaction()
        try {
            val args = arrayOf(clip)
            db.delete("attempts", "run IN (SELECT id FROM runs WHERE clip=?)", args)
            db.delete("edits", "run IN (SELECT id FROM runs WHERE clip=?)", args)
            db.delete("reader_notes", "run IN (SELECT id FROM runs WHERE clip=?)", args)
            db.delete("run_pace", "run IN (SELECT id FROM runs WHERE clip=?)", args)
            db.delete("run_speakers", "run IN (SELECT id FROM runs WHERE clip=?)", args)
            db.delete("language_notice_closed", "run IN (SELECT id FROM runs WHERE clip=?)", args)
            db.delete("clip_people", "clip=?", args)
            db.delete("clip_moments", "clip=?", args)
            db.delete("windows", "run IN (SELECT id FROM runs WHERE clip=?)", args)
            db.delete("runs", "clip=?", args)
            organization.forget(clip)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun backupBytes() = file.length() + File(file.path + "-wal").length()

    /** One SQLite snapshot per recording. Hand records to the writer one run at a time. */
    fun backupRows(clip: String, active: () -> Unit, write: (String?, JSONObject) -> Unit): List<String> {
        db.beginTransactionNonExclusive()
        try {
            val runs = runsFor(clip).asReversed().map { backupId(it.id) }
            backupCheck(runs.size <= BACKUP_RUNS)
            write(null, readBackupRows(db, clip, null, active))
            for (run in runs) {
                active()
                write(run, readBackupRows(db, clip, run, active))
            }
            db.setTransactionSuccessful()
            return runs
        } finally { db.endTransaction() }
    }

    fun committedBackup(token: String): Boolean {
        val cursor = db.rawQuery("SELECT 1 FROM library_restore_commit WHERE token=?", arrayOf(token))
        try { return cursor.moveToFirst() } finally { cursor.close() }
    }

    fun restoreBackup(token: String?, folders: List<Folder>, active: () -> Unit = {},
                      install: ((String, BackupClipData) -> Unit, (String, String, JSONObject) -> Unit) -> Unit) {
        db.beginTransactionNonExclusive()
        try {
            val placed = organization.restoreFolders(folders, active)
            install({ clip, data ->
                insertBackupRows(db, clip, data.records, null, active)
                organization.restoreLinks(clip, data.folder?.let(placed::getValue), data.tags, active)
            }, { clip, run, rows -> insertBackupRows(db, clip, rows, run, active) })
            // Exactly one token. It is committed with the rows, not with the filesystem renames.
            if (token != null) {
                db.delete("library_restore_commit", null, null)
                db.execSQL("INSERT INTO library_restore_commit(token) VALUES (?)", arrayOf(token))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    override fun close() = db.close()
}

internal class Runner(private val journal: Journal) {
    fun next(run: Run, audio: (Window) -> FloatArray, decoder: (FloatArray) -> Decoded, checkActive: () -> Unit,
             conditions: () -> WindowConditions? = { null }): Run {
        checkActive()
        val start = System.nanoTime()
        val window = Window.at(run.cursor, run.duration)
        val decoded = decoder(audio(window))
        checkActive()
        val stitched = stitch(decoded.lines, window, journal.seam(run, window.start - CONTEXT), run.nextID)
        checkActive()
        val seconds = (System.nanoTime() - start) / 1e9
        // Diagnostics must never cost a window.
        return journal.commit(run, stitched, decoded, window, seconds, runCatching(conditions).getOrNull())
    }
}
