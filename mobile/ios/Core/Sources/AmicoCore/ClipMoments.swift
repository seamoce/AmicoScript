import Foundation
import GRDB

/// A bookmark, a note, or both, on one moment of a recording.
/// Moments belong to the clip and are stored by audio time, so they survive corrections and new transcriptions.
public struct ClipMoment: Equatable, Identifiable, Sendable {
    public let id: UUID
    public let clipID: UUID
    /// Seconds in the original recording.
    public var at: Double
    public var bookmarked: Bool
    public var name: String?
    public var note: String?
    public let created: Date
    public var updated: Date

    public init(id: UUID = UUID(), clipID: UUID, at: Double, bookmarked: Bool, name: String? = nil, note: String? = nil,
                created: Date = Date(), updated: Date? = nil) {
        self.id = id
        self.clipID = clipID
        self.at = at
        self.bookmarked = bookmarked
        self.name = name
        self.note = note
        self.created = created
        self.updated = updated ?? created
    }

    public var hasNote: Bool { note != nil }
    /// Nothing left to keep: no bookmark and no note.
    public var isEmpty: Bool { !bookmarked && note == nil }

    /// Blank text is no text.
    func normalized() -> ClipMoment {
        var copy = self
        copy.name = Self.clean(name)
        copy.note = Self.clean(note)
        if !copy.bookmarked { copy.name = nil }
        return copy
    }

    private static func clean(_ text: String?) -> String? {
        guard let trimmed = text?.trimmingCharacters(in: .whitespacesAndNewlines), !trimmed.isEmpty else { return nil }
        return trimmed
    }
}

public enum MomentLines {
    /// The line a moment belongs to: the segment whose `start <= at < end`, otherwise the nearest one
    /// that starts before `at`. A moment before the first line belongs to the first line.
    public static func segment(for at: Double, in segments: [TranscriptSegment]) -> TranscriptSegment? {
        if let containing = segments.first(where: { $0.start <= at && at < $0.end }) { return containing }
        let before = segments.filter { $0.start <= at }
        if let nearest = before.max(by: { $0.start < $1.start }) { return nearest }
        return segments.min(by: { $0.start < $1.start })
    }

    /// Moments grouped by the id of the line each maps to, in time order.
    public static func byLine(_ moments: [ClipMoment], in segments: [TranscriptSegment]) -> [Int: [ClipMoment]] {
        var result: [Int: [ClipMoment]] = [:]
        for moment in moments.sorted(by: MomentLines.order) {
            if let line = segment(for: moment.at, in: segments) { result[line.id, default: []].append(moment) }
        }
        return result
    }

    public static func order(_ a: ClipMoment, _ b: ClipMoment) -> Bool {
        a.at == b.at ? a.created < b.created : a.at < b.at
    }
}

extension ClipMoment {
    static func install(_ db: Database) throws {
        try db.execute(sql: """
            CREATE TABLE clip_moments (
                id TEXT PRIMARY KEY NOT NULL,
                clipID TEXT NOT NULL REFERENCES clip(id) ON DELETE CASCADE,
                at REAL NOT NULL, bookmarked INTEGER NOT NULL, name TEXT, note TEXT,
                created REAL NOT NULL, updated REAL NOT NULL
            );
            CREATE INDEX clip_moments_by_clip ON clip_moments (clipID, at);
            """)
    }

    init(row: Row) throws {
        guard let id = UUID(uuidString: row["id"]), let clipID = UUID(uuidString: row["clipID"]) else {
            throw JobError.missing
        }
        self.init(id: id, clipID: clipID, at: row["at"], bookmarked: row["bookmarked"], name: row["name"], note: row["note"],
                  created: Date(timeIntervalSince1970: row["created"]), updated: Date(timeIntervalSince1970: row["updated"]))
    }
}

extension JobStore {
    /// Every bookmark and note of a recording, in time order.
    public func moments(clipID: UUID) throws -> [ClipMoment] {
        try queue.read { db in
            try Row.fetchAll(db, sql: "SELECT * FROM clip_moments WHERE clipID = ? ORDER BY at, created",
                             arguments: [clipID.uuidString]).map(ClipMoment.init(row:))
        }
    }

    /// Insert or update a moment. A moment with no bookmark and no note left is deleted.
    @discardableResult
    public func saveMoment(_ moment: ClipMoment) throws -> ClipMoment? {
        var moment = moment.normalized()
        moment.updated = Date()
        return try queue.write { db in
            if moment.isEmpty {
                try db.execute(sql: "DELETE FROM clip_moments WHERE id = ?", arguments: [moment.id.uuidString])
                return nil
            }
            try db.execute(sql: """
                INSERT INTO clip_moments (id, clipID, at, bookmarked, name, note, created, updated)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(id) DO UPDATE SET at = excluded.at, bookmarked = excluded.bookmarked,
                    name = excluded.name, note = excluded.note, updated = excluded.updated
                """, arguments: [moment.id.uuidString, moment.clipID.uuidString, moment.at, moment.bookmarked,
                                 moment.name, moment.note, moment.created.timeIntervalSince1970,
                                 moment.updated.timeIntervalSince1970])
            return moment
        }
    }
}

/// One exported bookmark or note, already resolved to its line and speaker.
public struct MomentExportEntry: Equatable, Sendable {
    public var at: Double
    public var speaker: String?
    public var title: String?
    public var quote: String?
    public var note: String?

    public init(at: Double, speaker: String?, title: String?, quote: String?, note: String?) {
        self.at = at
        self.speaker = speaker
        self.title = title
        self.quote = quote
        self.note = note
    }
}

public enum MomentExport {
    /// Markdown with the recording title, then one section per moment in time order.
    public static func markdown(title: String, entries: [MomentExportEntry]) -> Data {
        var blocks = ["# \(MarkdownText.escape(title))"]
        for entry in entries.sorted(by: { $0.at < $1.at }) {
            let heading = [clock(entry.at), entry.speaker, entry.title].compactMap { part in
                part.flatMap { $0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? nil : $0 }
            }
            blocks.append("## " + heading.enumerated().map { $0.offset == 0 ? $0.element : MarkdownText.escape($0.element) }
                .joined(separator: " · "))
            if let quote = entry.quote?.trimmingCharacters(in: .whitespacesAndNewlines), !quote.isEmpty {
                blocks.append("> " + MarkdownText.escape(quote))
            }
            if let note = entry.note?.trimmingCharacters(in: .whitespacesAndNewlines), !note.isEmpty {
                // Keep the note's own line breaks as hard breaks.
                blocks.append(note.split(whereSeparator: \.isNewline).map { MarkdownText.escape(String($0)) }
                    .joined(separator: "  \n"))
            }
        }
        return Data((blocks.joined(separator: "\n\n") + "\n").utf8)
    }

    static func clock(_ value: Double) -> String {
        let seconds = Int(max(0, value.isFinite ? value : 0))
        if seconds >= 3600 { return String(format: "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60) }
        return String(format: "%d:%02d", seconds / 60, seconds % 60)
    }
}
