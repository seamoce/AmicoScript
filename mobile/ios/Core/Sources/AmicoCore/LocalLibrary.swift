import Foundation
import GRDB

/// A search result points to the exact saved run and segment, even when a later
/// run exists for the same recording. Title matches have no playback offset.
public struct LibraryHit: Identifiable, Sendable {
    public var id: UUID { clip.id }
    public let clip: Clip
    public let jobID: UUID?
    public let segmentID: Int?
    public let timestamp: Double?
    public let excerpt: String?

    public init(clip: Clip, jobID: UUID? = nil, segmentID: Int? = nil, timestamp: Double? = nil, excerpt: String? = nil) {
        self.clip = clip
        self.jobID = jobID
        self.segmentID = segmentID
        self.timestamp = timestamp
        self.excerpt = excerpt
    }
}

/// The index is derived; it never replaces the audio or checkpoint journal.
enum LibraryIndex {
    static func install(in db: Database) throws {
        try db.execute(sql: """
            CREATE VIRTUAL TABLE library_fts USING fts5(
                text, clipID UNINDEXED, jobID UNINDEXED, segmentID UNINDEXED, timestamp UNINDEXED,
                tokenize = 'unicode61 remove_diacritics 2'
            )
            """)
        let clips = try Data.fetchCursor(db, sql: "SELECT payload FROM clip")
        let decoder = JSONDecoder()
        while let data = try clips.next() {
            try add(clip: decoder.decode(Clip.self, from: data), db: db)
        }
        let checkpoints = try Row.fetchCursor(db, sql: """
            SELECT job.clipID, checkpoint.jobID, checkpoint.segments
            FROM checkpoint JOIN job ON job.id = checkpoint.jobID
            """)
        while let row = try checkpoints.next() {
            try add(segments: decoder.decode([TranscriptSegment].self, from: row["segments"]),
                    jobID: row["jobID"], clipID: row["clipID"], db: db)
        }
    }

    static func add(clip: Clip, db: Database) throws {
        try db.execute(sql: "INSERT INTO library_fts (text, clipID) VALUES (?, ?)",
                       arguments: [clip.displayTitle, clip.id.uuidString])
    }

    static func add(segments: [TranscriptSegment], jobID: String, clipID: String, db: Database) throws {
        for segment in segments {
            try db.execute(sql: "INSERT INTO library_fts (text, clipID, jobID, segmentID, timestamp) VALUES (?, ?, ?, ?, ?)",
                           arguments: [segment.text, clipID, jobID, segment.id, segment.start])
        }
    }

    static func search(_ query: String, db: Database) throws -> [LibraryHit] {
        guard let pattern = FTS5Pattern(matchingAllPrefixesIn: String(query.prefix(160))) else { return [] }
        let rows = try Row.fetchAll(db, sql: """
            WITH matches AS (
                SELECT library_fts.*, ROW_NUMBER() OVER (
                    PARTITION BY library_fts.clipID
                    ORDER BY library_fts.jobID IS NULL, job.rowid DESC, CAST(library_fts.segmentID AS INTEGER)
                ) AS position
                FROM library_fts LEFT JOIN job ON job.id = library_fts.jobID
                WHERE library_fts MATCH ?
            )
            SELECT clip.payload, matches.jobID, matches.segmentID, matches.timestamp, matches.text
            FROM matches JOIN clip ON clip.id = matches.clipID
            WHERE position = 1 ORDER BY clip.rowid DESC
            """, arguments: [pattern])
        let decoder = JSONDecoder()
        return try rows.map { row in
            let jobID: String? = row["jobID"]
            return LibraryHit(clip: try decoder.decode(Clip.self, from: row["payload"]),
                              jobID: jobID.flatMap(UUID.init(uuidString:)), segmentID: row["segmentID"],
                              timestamp: row["timestamp"], excerpt: jobID == nil ? nil : row["text"])
        }
    }
}
