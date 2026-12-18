import Foundation
import GRDB

extension SpeakerLabels {
    static func install(_ db: Database) throws {
        try db.execute(sql: """
            CREATE TABLE clip_people (clipID TEXT PRIMARY KEY NOT NULL REFERENCES clip(id) ON DELETE CASCADE, names BLOB NOT NULL);
            CREATE TABLE job_speakers (jobID TEXT PRIMARY KEY NOT NULL REFERENCES job(id) ON DELETE CASCADE, labels BLOB NOT NULL, updated REAL NOT NULL);
            """)
    }
}

extension JobStore {
    public func people(clipID: UUID) throws -> [String]? {
        try queue.read { db in
            try Data.fetchOne(db, sql: "SELECT names FROM clip_people WHERE clipID = ?", arguments: [clipID.uuidString])
                .map { try JSONDecoder().decode([String].self, from: $0) }
        }
    }

    public func savePeople(clipID: UUID, names: [String]) throws {
        try queue.write { db in
            try db.execute(sql: "INSERT OR REPLACE INTO clip_people VALUES (?, ?)",
                           arguments: [clipID.uuidString, JSONEncoder().encode(names)])
        }
    }

    public func speakerLabels(jobID: UUID) throws -> SpeakerLabels? {
        try queue.read { try Self.readSpeakerLabels(jobID, db: $0) }
    }

    static func readSpeakerLabels(_ id: UUID, db: Database) throws -> SpeakerLabels? {
        try Data.fetchOne(db, sql: "SELECT labels FROM job_speakers WHERE jobID = ?", arguments: [id.uuidString])
            .map { try JSONDecoder().decode(SpeakerLabels.self, from: $0) }
    }

    public func saveSpeakerLabels(jobID: UUID, labels: SpeakerLabels) throws {
        try queue.write { try Self.writeLabels(labels, id: jobID, db: $0) }
    }

    private static func writeLabels(_ labels: SpeakerLabels, id: UUID, db: Database) throws {
        try db.execute(sql: "INSERT OR REPLACE INTO job_speakers VALUES (?, ?, ?)",
                       arguments: [id.uuidString, JSONEncoder().encode(labels), Date().timeIntervalSince1970])
    }

    @discardableResult
    public func applySpeakerTurns(_ turns: [VoiceTurn], jobID: UUID, clipID: UUID, people: [String]?) throws -> SpeakerLabels? {
        try queue.write { db in
            let history = try Row.fetchCursor(db, sql: """
                SELECT jobID, labels FROM job_speakers JOIN job ON job.id = jobID
                WHERE job.clipID = ? ORDER BY (jobID = ?) DESC, updated DESC
                """, arguments: [clipID.uuidString, jobID.uuidString])
            var previous: SpeakerLabels?
            var sourceID: String?
            while let source = try history.next() {
                let candidate = try JSONDecoder().decode(SpeakerLabels.self, from: source["labels"])
                guard !candidate.voices.isEmpty else { continue }
                previous = candidate
                sourceID = source["jobID"]
                break
            }
            let lines = try Self.originalSegments(jobID, db: db)
            if let result = SpeakerLabels.build(turns: turns, lines: lines, people: people,
                                                previous: previous, sameVersion: sourceID == jobID.uuidString) {
                try Self.writeLabels(result, id: jobID, db: db)
                return result
            }
            if let previous, sourceID == jobID.uuidString { return previous }
            try Self.writeLabels(.noVoices, id: jobID, db: db)
            return .noVoices
        }
    }
}
