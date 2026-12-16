import Foundation
import GRDB

public struct RecordingFolder: Identifiable, Hashable, Sendable {
    public let id: UUID
    public let name: String
}

public struct LibraryRecording: Identifiable, Sendable {
    public var id: UUID { clip.id }
    public let clip: Clip
    public let excerpt: String?
    public let savedSeconds: Double?
    public let folderID: UUID?
    public let tags: [String]
}

public struct LibrarySnapshot: Sendable {
    public let recordings: [LibraryRecording]
    public let folders: [RecordingFolder]
}

enum LibraryOrganization {
    static func install(_ db: Database) throws {
        try db.execute(sql: """
            CREATE TABLE folder (id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL COLLATE NOCASE UNIQUE);
            CREATE TABLE clip_folder (clipID TEXT PRIMARY KEY NOT NULL REFERENCES clip(id) ON DELETE CASCADE,
                folderID TEXT NOT NULL REFERENCES folder(id));
            CREATE TABLE tag (name TEXT PRIMARY KEY NOT NULL);
            CREATE TABLE clip_tag (clipID TEXT NOT NULL REFERENCES clip(id) ON DELETE CASCADE,
                tag TEXT NOT NULL REFERENCES tag(name), PRIMARY KEY (clipID, tag));
            CREATE TABLE segment_edit (jobID TEXT NOT NULL REFERENCES job(id) ON DELETE CASCADE,
                segmentID INTEGER NOT NULL, text TEXT NOT NULL, PRIMARY KEY (jobID, segmentID));
            CREATE TABLE pending_audio_removal (id TEXT PRIMARY KEY NOT NULL, fileExtension TEXT NOT NULL);
            """)
    }
}

extension JobStore {
    public func librarySnapshot() throws -> LibrarySnapshot {
        try queue.read { db in
            let folders = try Row.fetchAll(db, sql: "SELECT id, name FROM folder ORDER BY name COLLATE NOCASE").compactMap { row -> RecordingFolder? in
                guard let id = UUID(uuidString: row["id"]) else { return nil }
                return RecordingFolder(id: id, name: row["name"])
            }
            var tags: [String: [String]] = [:]
            for row in try Row.fetchAll(db, sql: "SELECT clipID, tag FROM clip_tag ORDER BY tag") {
                tags[row["clipID"], default: []].append(row["tag"])
            }
            let rows = try Row.fetchAll(db, sql: """
                WITH status AS (
                    SELECT id, clipID, rowid,
                        json_extract(CAST(payload AS TEXT), '$.duration') AS duration,
                        json_extract(CAST(payload AS TEXT), '$.nextWindow') * ? AS saved
                    FROM job
                ), ranked AS (
                    SELECT *, ROW_NUMBER() OVER (PARTITION BY clipID ORDER BY saved >= duration DESC, saved > 0 DESC, rowid DESC) AS position
                    FROM status
                )
                SELECT clip.id, clip.payload, clip_folder.folderID,
                    CASE WHEN ranked.saved < ranked.duration THEN ranked.saved END AS partial,
                    (SELECT COALESCE(segment_edit.text, json_extract(CAST(checkpoint.segments AS TEXT), '$[0].text'))
                        FROM checkpoint LEFT JOIN segment_edit ON segment_edit.jobID = checkpoint.jobID
                            AND segment_edit.segmentID = json_extract(CAST(checkpoint.segments AS TEXT), '$[0].id')
                        WHERE checkpoint.jobID = ranked.id AND json_array_length(CAST(checkpoint.segments AS TEXT)) > 0
                        ORDER BY checkpoint.ordinal LIMIT 1) AS excerpt
                FROM clip LEFT JOIN ranked ON ranked.clipID = clip.id AND ranked.position = 1
                    LEFT JOIN clip_folder ON clip_folder.clipID = clip.id
                ORDER BY clip.rowid DESC
                """, arguments: [TranscriptionRunner.stride])
            let decoder = JSONDecoder()
            let recordings = try rows.map { row in
                let clip = try decoder.decode(Clip.self, from: row["payload"])
                let folder: String? = row["folderID"]
                return LibraryRecording(clip: clip, excerpt: row["excerpt"], savedSeconds: row["partial"],
                                        folderID: folder.flatMap(UUID.init(uuidString:)), tags: tags[clip.id.uuidString] ?? [])
            }
            return LibrarySnapshot(recordings: recordings, folders: folders)
        }
    }

    @discardableResult
    public func renameClip(_ id: UUID, to title: String) throws -> Clip {
        try queue.write { try Self.renameClip(id, to: title, db: $0) }
    }

    static func renameClip(_ id: UUID, to title: String, db: Database) throws -> Clip {
        let title = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !title.isEmpty else { throw LibraryIssue.emptyName }
        guard var clip = try Self.readClip(id, db: db) else { throw JobError.missing }
        clip.title = title
        try db.execute(sql: "UPDATE clip SET payload = ? WHERE id = ?", arguments: [JSONEncoder().encode(clip), id.uuidString])
        try db.execute(sql: "DELETE FROM library_fts WHERE clipID = ? AND jobID IS NULL", arguments: [id.uuidString])
        try LibraryIndex.add(clip: clip, db: db)
        return clip
    }

    @discardableResult
    public func createFolder(_ name: String) throws -> RecordingFolder {
        let name = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !name.isEmpty else { throw LibraryIssue.emptyName }
        return try queue.write { db in
            if try String.fetchOne(db, sql: "SELECT id FROM folder WHERE name = ?", arguments: [name]) != nil {
                throw LibraryIssue.folderExists
            }
            let folder = RecordingFolder(id: UUID(), name: name)
            try db.execute(sql: "INSERT INTO folder VALUES (?, ?)", arguments: [folder.id.uuidString, folder.name])
            return folder
        }
    }

    /// Unfiles the recordings without touching their audio or transcripts.
    public func deleteFolder(_ id: UUID) throws {
        try queue.write { db in
            try db.execute(sql: "DELETE FROM clip_folder WHERE folderID = ?", arguments: [id.uuidString])
            try db.execute(sql: "DELETE FROM folder WHERE id = ?", arguments: [id.uuidString])
        }
    }

    public func moveClips(_ ids: Set<UUID>, to folder: UUID?) throws {
        try queue.write { db in
            for id in ids {
                try db.execute(sql: "DELETE FROM clip_folder WHERE clipID = ?", arguments: [id.uuidString])
                if let folder {
                    try db.execute(sql: "INSERT INTO clip_folder VALUES (?, ?)", arguments: [id.uuidString, folder.uuidString])
                }
            }
        }
    }

    public func addTag(_ name: String, to ids: Set<UUID>) throws {
        let tag = name.lowercased().trimmingCharacters(in: .whitespacesAndNewlines)
            .drop(while: { $0 == "#" }).split(whereSeparator: \.isWhitespace).joined(separator: "-")
        guard !tag.isEmpty else { throw LibraryIssue.emptyName }
        try queue.write { db in
            try db.execute(sql: "INSERT OR IGNORE INTO tag VALUES (?)", arguments: [tag])
            for id in ids {
                try db.execute(sql: "INSERT OR IGNORE INTO clip_tag VALUES (?, ?)", arguments: [id.uuidString, tag])
            }
        }
    }

    public func removeTag(_ name: String, from id: UUID) throws {
        try queue.write { db in
            try db.execute(sql: "DELETE FROM clip_tag WHERE clipID = ? AND tag = ?", arguments: [id.uuidString, name])
        }
    }

    /// Removes the tag from the library and from every recording that uses it.
    public func deleteTag(_ name: String) throws {
        try queue.write { db in
            try db.execute(sql: "DELETE FROM clip_tag WHERE tag = ?", arguments: [name])
            try db.execute(sql: "DELETE FROM tag WHERE name = ?", arguments: [name])
        }
    }

    public func jobs(clipID: UUID) throws -> [Job] {
        try queue.read { db in
            try Data.fetchAll(db, sql: "SELECT payload FROM job WHERE clipID = ? ORDER BY rowid DESC",
                              arguments: [clipID.uuidString]).map { try JSONDecoder().decode(Job.self, from: $0) }
        }
    }

    /// Corrected text is a separate overlay. The original checkpoint and its word times are never rewritten.
    public func correctSegment(jobID: UUID, segmentID: Int, text: String?) throws {
        let cleaned = text?.trimmingCharacters(in: .whitespacesAndNewlines)
        if cleaned?.isEmpty == true { throw LibraryIssue.emptyText }
        try queue.write { db in
            guard let clipID = try String.fetchOne(db, sql: "SELECT clipID FROM job WHERE id = ?", arguments: [jobID.uuidString]),
                  var segment = try Self.originalSegments(jobID, db: db).first(where: { $0.id == segmentID }) else { throw JobError.missing }
            let edited = try String.fetchOne(db, sql: "SELECT text FROM segment_edit WHERE jobID = ? AND segmentID = ?",
                                             arguments: [jobID.uuidString, segmentID])
            guard (edited ?? segment.text) != (cleaned ?? segment.text) else { return }
            if let cleaned, cleaned != segment.text {
                try db.execute(sql: "INSERT OR REPLACE INTO segment_edit VALUES (?, ?, ?)", arguments: [jobID.uuidString, segmentID, cleaned])
                segment.text = cleaned
            } else {
                try db.execute(sql: "DELETE FROM segment_edit WHERE jobID = ? AND segmentID = ?", arguments: [jobID.uuidString, segmentID])
            }
            try db.execute(sql: "DELETE FROM library_fts WHERE jobID = ? AND segmentID = ?", arguments: [jobID.uuidString, segmentID])
            try LibraryIndex.add(segments: [segment], jobID: jobID.uuidString, clipID: clipID, db: db)
            try Self.invalidateSummary(jobID: jobID, db: db)
        }
    }

    public func deleteClips(_ ids: Set<UUID>) throws {
        try queue.write { db in
            for id in ids {
                guard let clip = try Self.readClip(id, db: db) else { continue }
                // A marker can survive publishing a capture if iOS stopped between commit and cleanup.
                // This is a saved clip, not an unsaved draft, so remove that redundant marker.
                let marker = draftMarker(id)
                if FileManager.default.fileExists(atPath: marker.path) { try FileManager.default.removeItem(at: marker) }
                try db.execute(sql: """
                    INSERT OR IGNORE INTO pending_audio_removal VALUES (?, ?);
                    DELETE FROM library_fts WHERE clipID = ?;
                    DELETE FROM checkpoint WHERE jobID IN (SELECT id FROM job WHERE clipID = ?);
                    DELETE FROM job WHERE clipID = ?;
                    DELETE FROM clip WHERE id = ?;
                    """, arguments: [id.uuidString, clip.fileExtension, id.uuidString, id.uuidString, id.uuidString, id.uuidString])
            }
        }
        try? removeDeletedAudio()
    }

    func removeDeletedAudio() throws {
        let removals = try queue.read { db in try Row.fetchAll(db, sql: "SELECT id, fileExtension FROM pending_audio_removal") }
        for row in removals {
            let raw: String = row["id"]
            guard let id = UUID(uuidString: raw), !FileManager.default.fileExists(atPath: draftMarker(id).path) else { continue }
            let ext: String = row["fileExtension"]
            guard ["m4a", "wav", "audio"].contains(ext) else { continue }
            let url = audioPath(id: id, fileExtension: ext)
            do { if FileManager.default.fileExists(atPath: url.path) { try FileManager.default.removeItem(at: url) } }
            catch { continue } // Retry next launch, even if the device was locked during deletion.
            try queue.write { try $0.execute(sql: "DELETE FROM pending_audio_removal WHERE id = ?", arguments: [raw]) }
        }
    }

    private enum LibraryIssue: LocalizedError {
        case emptyName, emptyText, folderExists

        var errorDescription: String? {
            switch self {
            case .emptyName: "Enter a name first."
            case .emptyText: "The corrected line cannot be empty."
            case .folderExists: "A folder already has that name."
            }
        }
    }
}
