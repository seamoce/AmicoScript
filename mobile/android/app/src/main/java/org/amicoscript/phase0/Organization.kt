package org.amicoscript.phase0

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import java.util.Locale
import java.util.UUID

internal data class Folder(val id: String, val name: String)

/** An opened folder. A null [folder] holds the recordings without one. */
internal data class LibraryPlace(val folder: String?) : java.io.Serializable

/** What the library shows: everything or one [place], narrowed to the recordings with all of [tags]. */
internal data class LibraryFilter(val place: LibraryPlace? = null, val tags: List<String> = emptyList()) : java.io.Serializable {
    fun toggle(tag: String) = copy(tags = if (tag in tags) tags - tag else tags + tag)
}

/** The [picked] recordings that are still [shown]. Null is no selection, while an empty list is one with nothing in it yet. */
internal fun shownPicks(picked: List<String>?, shown: List<String>): List<String>? =
    picked?.filter(shown::contains)?.takeIf { shown.isNotEmpty() && (it.isNotEmpty() || picked.isEmpty()) }

/** Taking the last recording off leaves selection. */
internal fun togglePick(picked: List<String>?, clip: String): List<String>? =
    if (picked != null && clip in picked) (picked - clip).ifEmpty { null } else picked.orEmpty() + clip

internal class FolderExists : IllegalArgumentException()

internal data class LibraryOrganization(val folders: List<Folder> = emptyList(), val folderOf: Map<String, String> = emptyMap(),
                                        val tagsOf: Map<String, List<String>> = emptyMap()) {
    fun folder(clip: String): Folder? = folderOf[clip]?.let { id -> folders.firstOrNull { it.id == id } }
    fun tags(clip: String): List<String> = tagsOf[clip].orEmpty()
    fun includes(filter: LibraryFilter, clip: String) =
        (filter.place == null || folderOf[clip] == filter.place.folder) && tags(clip).containsAll(filter.tags)
    /** Without a deleted folder, or tags no recording has any more. */
    fun kept(filter: LibraryFilter) = LibraryFilter(
        filter.place?.takeIf { place -> place.folder == null || folders.any { it.id == place.folder } },
        filter.tags.filter { tag -> tagsOf.values.any { tag in it } })
    /** Each tag with the recordings left by choosing it too, most first. A chosen one always stays, so it can be taken off. */
    fun tagChoices(filter: LibraryFilter, clips: Collection<String>): List<Pair<String, Int>> {
        val shown = clips.filter { includes(filter, it) }
        return tagCounts.map { (tag, _) -> tag to shown.count { tag in tags(it) } }.filter { (tag, left) -> left > 0 || tag in filter.tags }
            .sortedByDescending { it.second }
    }
    /** Most used first. */
    val tagCounts: List<Pair<String, Int>> get() = tagsOf.values.flatten().groupingBy { it }.eachCount().toList()
        .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
}

/** Folders and tags share the journal's database, so deleting a recording drops its links in the same transaction. */
internal class Organization(private val db: SQLiteDatabase) {
    init {
        db.execSQL("CREATE TABLE IF NOT EXISTS folders(id TEXT PRIMARY KEY, name TEXT NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS clip_folder(clip TEXT PRIMARY KEY, folder TEXT NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS clip_tag(clip TEXT NOT NULL, tag TEXT NOT NULL, PRIMARY KEY(clip,tag))")
    }

    private fun <T> write(action: () -> T): T {
        db.beginTransaction()
        try { return action().also { db.setTransactionSuccessful() } } finally { db.endTransaction() }
    }
    private fun pairs(sql: String) = db.rawQuery(sql, null).use { c -> buildList { while (c.moveToNext()) add(c.getString(0) to c.getString(1)) } }
    private fun folders() = pairs("SELECT id,name FROM folders").map { Folder(it.first, it.second) }.sortedBy { it.name.lowercase() }

    fun snapshot(): LibraryOrganization = write {
        LibraryOrganization(folders(), pairs("SELECT clip,folder FROM clip_folder").toMap(),
            pairs("SELECT clip,tag FROM clip_tag ORDER BY tag").groupBy({ it.first }, { it.second }))
    }

    fun createFolder(name: String): Folder = write {
        val clean = cleanFolderName(name)
        require(clean.isNotEmpty())
        if (folders().any { sameFolderName(it.name, clean) }) throw FolderExists()
        insertFolder(clean)
    }

    private fun insertFolder(name: String) = Folder(UUID.randomUUID().toString(), name).also { folder ->
        db.insertOrThrow("folders", null, ContentValues().apply { put("id", folder.id); put("name", folder.name) })
    }

    /** Inside the journal restore transaction. The backup's IDs are only keys into this map. */
    fun restoreFolders(incoming: List<Folder>, active: () -> Unit): Map<String, String> {
        val local = folders().toMutableList()
        return incoming.associate { folder ->
            active()
            val name = cleanFolderName(folder.name)
            val destination = local.firstOrNull { sameFolderName(it.name, name) } ?: insertFolder(name).also(local::add)
            folder.id to destination.id
        }
    }

    /** New clip only. Insert the exact stored tags, without transforming or replacing anything. */
    fun restoreLinks(clip: String, folder: String?, tags: List<String>, active: () -> Unit) {
        val cursor = db.rawQuery("SELECT 1 FROM clip_folder WHERE clip=? UNION ALL SELECT 1 FROM clip_tag WHERE clip=? LIMIT 1", arrayOf(clip, clip))
        try { backupCheck(!cursor.moveToFirst()) } finally { cursor.close() }
        folder?.let { db.execSQL("INSERT INTO clip_folder(clip,folder) VALUES (?,?)", arrayOf(clip, it)) }
        for (tag in tags) {
            active()
            db.execSQL("INSERT INTO clip_tag(clip,tag) VALUES (?,?)", arrayOf(clip, tag))
        }
    }

    /** Its recordings stay, without a folder. */
    fun deleteFolder(id: String) = write {
        db.delete("clip_folder", "folder=?", arrayOf(id))
        db.delete("folders", "id=?", arrayOf(id))
    }

    fun move(clips: Collection<String>, folder: String?) = write {
        require(folder == null || folders().any { it.id == folder })
        for (clip in clips) {
            db.delete("clip_folder", "clip=?", arrayOf(clip))
            if (folder != null) db.insertOrThrow("clip_folder", null, ContentValues().apply { put("clip", clip); put("folder", folder) })
        }
    }

    fun addTag(name: String, clips: Collection<String>) = write {
        val tag = cleanTag(name)
        require(tag.isNotEmpty())
        for (clip in clips) db.insertWithOnConflict("clip_tag", null, ContentValues().apply { put("clip", clip); put("tag", tag) },
            SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun removeTag(tag: String, clips: Collection<String>) = write {
        for (clip in clips) db.delete("clip_tag", "clip=? AND tag=?", arrayOf(clip, tag))
    }
    fun deleteTag(tag: String) = write { db.delete("clip_tag", "tag=?", arrayOf(tag)) }

    /** Call inside the journal's deletion transaction, or for a discarded draft. */
    fun forget(clip: String) {
        db.delete("clip_folder", "clip=?", arrayOf(clip))
        db.delete("clip_tag", "clip=?", arrayOf(clip))
    }
}

private val blanks = Regex("[\\s\\p{Cntrl}]+")
internal fun cleanFolderName(name: String) = name.replace(blanks, " ").trim()
private fun sameFolderName(a: String, b: String) = a.equals(b, ignoreCase = true)

/** Same rule as iOS: no leading #, lower case, hyphens for spaces. */
internal fun cleanTag(name: String) = name.lowercase(Locale.ROOT).trim().trimStart('#').replace(blanks, " ").trim().replace(' ', '-')
