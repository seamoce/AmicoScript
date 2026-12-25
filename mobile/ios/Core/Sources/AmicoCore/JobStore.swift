import CryptoKit
import Foundation
import GRDB

public enum Engine: String, Codable, CaseIterable, Identifiable, Sendable {
    case whisper, parakeet

    public var id: String { rawValue }
    public var title: String {
        switch self {
        case .whisper: "Whisper Small"
        case .parakeet: "Parakeet v3"
        }
    }
}

public struct TranscriptionOptions: Codable, Equatable, Sendable {
    public var engine: Engine
    public var includeWords: Bool

    public init(engine: Engine, includeWords: Bool) {
        self.engine = engine
        self.includeWords = includeWords
    }
}

public struct Clip: Codable, Identifiable, Sendable {
    public let id: UUID
    public let name: String
    public let sha256: String
    public let duration: Double
    let fileExtension: String
    public var title: String? = nil
    public var createdAt: Date? = nil

    public var displayTitle: String {
        title ?? (name as NSString).deletingPathExtension
    }
}

/// The recorder writes ordered parts until the draft is saved as one library file.
/// Finalized parts can be recovered after relaunch even if the last part was interrupted.
public struct RecordingDraft: Identifiable, Sendable {
    public let id: UUID
    public let audioURL: URL
    public let partsDirectory: URL
    public let createdAt: Date
    public let duration: Double?
    public let canResume: Bool
}

public struct RunHealth: Codable, Sendable {
    public var peakFootprintBytes: UInt64?
    public var initialThermal: String
    public var highestThermal: String
    public var finalThermal: String
    public var initialBatteryPercent: Double?
    public var finalBatteryPercent: Double?
    public var initialPower: String
    public var finalPower: String
    public var wallSeconds: Double
    public var endedNormally: Bool

    public init(peakFootprintBytes: UInt64?, initialThermal: String, highestThermal: String,
                finalThermal: String, initialBatteryPercent: Double?, finalBatteryPercent: Double?,
                initialPower: String, finalPower: String, wallSeconds: Double, endedNormally: Bool) {
        self.peakFootprintBytes = peakFootprintBytes
        self.initialThermal = initialThermal
        self.highestThermal = highestThermal
        self.finalThermal = finalThermal
        self.initialBatteryPercent = initialBatteryPercent
        self.finalBatteryPercent = finalBatteryPercent
        self.initialPower = initialPower
        self.finalPower = finalPower
        self.wallSeconds = wallSeconds
        self.endedNormally = endedNormally
    }
}

public struct BenchmarkPlatform: Codable, Sendable {
    public let hardware: String
    public let os: String
    public let simulator: Bool
    public let lowPowerMode: Bool
    public let appVersion: String

    public init(hardware: String, os: String, simulator: Bool, lowPowerMode: Bool, appVersion: String) {
        self.hardware = hardware
        self.os = os
        self.simulator = simulator
        self.lowPowerMode = lowPowerMode
        self.appVersion = appVersion
    }
}

public struct PreparationTiming: Codable, Sendable {
    public let downloadSeconds: Double
    public let firstLoadSeconds: Double
    public let preparedAt: Date

    public init(downloadSeconds: Double, firstLoadSeconds: Double, preparedAt: Date) {
        self.downloadSeconds = downloadSeconds
        self.firstLoadSeconds = firstLoadSeconds
        self.preparedAt = preparedAt
    }
}

public struct RunAttempt: Codable, Sendable {
    public let warmLoadSeconds: Double
    public let warmLoadPeakFootprintBytes: UInt64?
    public let platform: BenchmarkPlatform
    public var health: RunHealth?
}

public enum RunStopReason: String, Codable, Sendable {
    case user, background, failed
}

/// Local summary state for a run. Edits advance the revision so an in-flight result cannot overwrite newer text.
public struct TranscriptSummary: Codable, Sendable {
    public fileprivate(set) var revision = 0
    /// Legacy paragraph summaries remain readable until the user regenerates them.
    public fileprivate(set) var text: String? = nil
    public fileprivate(set) var notes: SummaryNotes? = nil

    public var hasContent: Bool { text != nil || notes != nil }
}

public struct Job: Codable, Identifiable, Sendable {
    public let id: UUID
    public let clipID: UUID
    public let options: TranscriptionOptions
    public let duration: Double
    public let checkpointVersion: Int
    public let modelPreparation: PreparationTiming?
    public fileprivate(set) var nextWindow = 0
    public fileprivate(set) var segmentCount = 0
    public fileprivate(set) var processingSeconds = 0.0
    public fileprivate(set) var languages: [String] = []
    public fileprivate(set) var attempts: [RunAttempt] = []
    public fileprivate(set) var stopReason: RunStopReason? = nil
    public fileprivate(set) var summary: TranscriptSummary? = nil

    public var completedSeconds: Double { min(duration, Double(nextWindow) * TranscriptionRunner.stride) }
    public var isComplete: Bool { completedSeconds >= duration }
    public var summaryRevision: Int? { isComplete && segmentCount > 0 ? summary?.revision ?? 0 : nil }
    public var rtf: Double? { completedSeconds > 0 ? processingSeconds / completedSeconds : nil }
}

public enum JobError: LocalizedError {
    case missing, staleCheckpoint, checkpointVersion, staleSummary
    public var errorDescription: String? {
        switch self {
        case .missing: "The selected recording or run was not found."
        case .staleCheckpoint: "This run has already advanced. Reload its checkpoint before continuing."
        case .checkpointVersion: "This run uses an older checkpoint format. Start a new run to transcribe it again."
        case .staleSummary: "The summary no longer matches the current transcript."
        }
    }
}

/// The private recording copy and job journal live under the same app-support directory.
/// A checkpoint advances the cursor, stores segments and adds processing time atomically.
public struct JobStore: Sendable {
    let queue: DatabaseQueue
    private let recordings: URL
    private let drafts: URL
    private let speakerSnapshot: URL

    public init(directory: URL) throws {
        recordings = directory.appending(path: "Recordings", directoryHint: .isDirectory)
        drafts = directory.appending(path: "PendingCaptures", directoryHint: .isDirectory)
        speakerSnapshot = directory.appending(path: "Jobs-before-speakers.sqlite")
        try FileManager.default.createDirectory(at: recordings, withIntermediateDirectories: true)
        try FileManager.default.createDirectory(at: drafts, withIntermediateDirectories: true)
        // Local data stays out of iCloud device backups as well as out of remote inference.
        var root = directory
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try root.setResourceValues(values)
        queue = try DatabaseQueue(path: directory.appending(path: "Jobs.sqlite").path)
        var migrator = DatabaseMigrator()
        migrator.registerMigration("checkpoint-journal-v1") { db in
            try db.execute(sql: """
                CREATE TABLE clip (id TEXT PRIMARY KEY NOT NULL, payload BLOB NOT NULL);
                CREATE TABLE job (
                    id TEXT PRIMARY KEY NOT NULL, clipID TEXT NOT NULL REFERENCES clip(id),
                    engine TEXT NOT NULL, payload BLOB NOT NULL
                );
                CREATE INDEX job_by_clip_engine ON job (clipID, engine);
                CREATE TABLE checkpoint (
                    jobID TEXT NOT NULL REFERENCES job(id), ordinal INTEGER NOT NULL,
                    segments BLOB NOT NULL, deferredWords BLOB NOT NULL, PRIMARY KEY (jobID, ordinal)
                );
                """)
        }
        migrator.registerMigration("local-library-search-v1") { db in
            try LibraryIndex.install(in: db)
        }
        migrator.registerMigration("library-organization-v1", migrate: LibraryOrganization.install)
        migrator.registerMigration("speaker-labels-v1", migrate: SpeakerLabels.install)
        migrator.registerMigration("clip-moments-v1", migrate: ClipMoment.install)
        try Self.snapshotBeforeSpeakerMigration(queue, snapshot: speakerSnapshot)
        try migrator.migrate(queue)
        // Retry on a later open if storage is temporarily unavailable.
        try? retireStaleSpeakerSnapshot()
        try? removeDeletedAudio()
    }

    /// This local upgrade keeps a consistent snapshot in the same excluded-from-backup container.
    /// No copying of individual SQLite or WAL files, and no migration unless the snapshot succeeds.
    private static func snapshotBeforeSpeakerMigration(_ source: DatabaseQueue, snapshot: URL) throws {
        guard try source.read({ try $0.tableExists("job") && !$0.tableExists("job_speakers") }) else { return }
        let fs = FileManager.default
        if fs.fileExists(atPath: snapshot.path) { return }
        let staging = snapshot.deletingLastPathComponent().appending(path: ".Jobs-before-speakers-\(UUID()).sqlite")
        defer { try? fs.removeItem(at: staging) }
        do {
            let destination = try DatabaseQueue(path: staging.path)
            try source.backup(to: destination)
            guard try destination.read({ try String.fetchOne($0, sql: "PRAGMA quick_check") == "ok" }) else {
                throw CocoaError(.fileReadCorruptFile)
            }
            try destination.close()
        }
        try fs.moveItem(at: staging, to: snapshot)
    }

    /// The rollback copy must not outlive a successful user deletion.
    func retireSpeakerSnapshot() throws {
        do { try FileManager.default.removeItem(at: speakerSnapshot) }
        catch let error as CocoaError where error.code == .fileNoSuchFile { return }
    }

    private func retireStaleSpeakerSnapshot() throws {
        guard FileManager.default.fileExists(atPath: speakerSnapshot.path) else { return }
        // Older builds could delete a clip from the active database but leave the copy.
        let savedIDs: [String]
        do {
            let copy = try DatabaseQueue(path: speakerSnapshot.path, configuration: {
                var config = Configuration()
                config.readonly = true
                return config
            }())
            savedIDs = try copy.read { try String.fetchAll($0, sql: "SELECT id FROM clip") }
            try copy.close()
        }
        let hasDeletedClip = try queue.read { db in
            try savedIDs.contains { id in
                try String.fetchOne(db, sql: "SELECT id FROM clip WHERE id = ?", arguments: [id]) == nil
            }
        }
        if hasDeletedClip { try retireSpeakerSnapshot() }
    }

    /// The caller holds security-scoped access to source until this returns.
    public func importClip(from source: URL, id clipID: UUID = UUID()) throws -> Clip {
        if let existing = try queue.read({ try Self.readClip(clipID, db: $0) }) { return existing }
        let ext = source.pathExtension.lowercased()
        let usableExtension = (1...12).contains(ext.utf8.count) && ext.utf8.allSatisfy { (97...122).contains($0) || (48...57).contains($0) }
        let destination = audioPath(id: clipID, fileExtension: usableExtension ? ext : "audio")
        do {
            try Task.checkCancellation()
            // A shared receipt reuses its ID after a relaunch. Replace only an uncommitted copy.
            if FileManager.default.fileExists(atPath: destination.path) { try FileManager.default.removeItem(at: destination) }
            try FileManager.default.copyItem(at: source, to: destination)
            let clip = try Clip(id: clipID, name: source.lastPathComponent, sha256: Self.digest(destination),
                                duration: LocalAudio.duration(at: destination), fileExtension: destination.pathExtension,
                                createdAt: Date())
            try queue.write { try Self.insert(clip, db: $0) }
            return clip
        } catch {
            try? FileManager.default.removeItem(at: destination)
            throw error
        }
    }

    public func beginRecording() throws -> RecordingDraft {
        let id = UUID(), createdAt = Date()
        let directory = recordingPartsDirectory(id)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: false)
        do { try JSONEncoder().encode(createdAt).write(to: draftMarker(id), options: .atomic) }
        catch { try? FileManager.default.removeItem(at: directory); throw error }
        return RecordingDraft(id: id, audioURL: audioPath(id: id, fileExtension: "m4a"), partsDirectory: directory,
                              createdAt: createdAt, duration: nil, canResume: false)
    }

    public func pendingRecordings() throws -> [RecordingDraft] {
        let files = try FileManager.default.contentsOfDirectory(at: drafts, includingPropertiesForKeys: nil)
        return try files.compactMap { marker -> RecordingDraft? in
            guard marker.pathExtension == "json", let id = UUID(uuidString: marker.deletingPathExtension().lastPathComponent) else { return nil }
            if try queue.read({ try Self.readClip(id, db: $0) }) != nil {
                try? removeRecordingDraft(id)
                return nil
            }
            let url = audioPath(id: id, fileExtension: "m4a")
            let directory = recordingPartsDirectory(id)
            let parts = RecordingParts.files(in: directory)
            let hasAudio = FileManager.default.fileExists(atPath: url.path)
            guard hasAudio || !parts.isEmpty else { return nil }
            let duration = hasAudio ? (try? LocalAudio.duration(at: url)) ?? 0 :
                parts.compactMap { try? LocalAudio.duration(at: $0) }.reduce(0, +)
            let date = (try? JSONDecoder().decode(Date.self, from: Data(contentsOf: marker))) ?? .distantPast
            return RecordingDraft(id: id, audioURL: url, partsDirectory: directory,
                                  createdAt: date, duration: duration > 0 ? duration : nil, canResume: !hasAudio && duration > 0)
        }.sorted { $0.createdAt > $1.createdAt }
    }

    /// Assemble before committing. Relaunch between assembly and the commit reuses the
    /// finished file; relaunch after the commit but before cleanup returns the same clip.
    public func saveRecording(_ draft: RecordingDraft) async throws -> Clip {
        let url = draft.audioURL
        if let clip = try await queue.read({ try Self.readClip(draft.id, db: $0) }) { return clip }
        try await RecordingParts.assemble(in: draft.partsDirectory, to: url)
        let stamp = draft.createdAt.ISO8601Format().replacingOccurrences(of: ":", with: "-")
        let clip = try Clip(id: draft.id, name: "Recording \(stamp).m4a", sha256: Self.digest(url),
                            duration: LocalAudio.duration(at: url), fileExtension: "m4a", createdAt: draft.createdAt)
        try await queue.write { try Self.insert(clip, db: $0) }
        try? removeRecordingDraft(draft.id)
        return clip
    }

    public func discardRecording(_ draft: RecordingDraft) throws {
        let url = draft.audioURL
        try queue.write { db in
            guard try Self.readClip(draft.id, db: db) == nil else { return }
            if FileManager.default.fileExists(atPath: url.path) { try FileManager.default.removeItem(at: url) }
            try removeRecordingDraft(draft.id)
        }
    }

    private func draftMarker(_ id: UUID) -> URL { drafts.appending(path: id.uuidString).appendingPathExtension("json") }

    private func recordingPartsDirectory(_ id: UUID) -> URL { drafts.appending(path: id.uuidString, directoryHint: .isDirectory) }

    func removeRecordingDraft(_ id: UUID) throws {
        let fm = FileManager.default
        for url in [recordingPartsDirectory(id), draftMarker(id)] where fm.fileExists(atPath: url.path) {
            try fm.removeItem(at: url)
        }
    }

    private static func insert(_ clip: Clip, db: Database) throws {
        try db.execute(sql: "INSERT INTO clip (id, payload) VALUES (?, ?)",
                       arguments: [clip.id.uuidString, JSONEncoder().encode(clip)])
        try LibraryIndex.add(clip: clip, db: db)
    }

    static func readClip(_ id: UUID, db: Database) throws -> Clip? {
        guard let data = try Data.fetchOne(db, sql: "SELECT payload FROM clip WHERE id = ?", arguments: [id.uuidString])
        else { return nil }
        return try JSONDecoder().decode(Clip.self, from: data)
    }

    public func audioURL(for clip: Clip) -> URL { audioPath(id: clip.id, fileExtension: clip.fileExtension) }

    func audioPath(id: UUID, fileExtension: String) -> URL {
        recordings.appending(path: id.uuidString).appendingPathExtension(fileExtension)
    }

    public func clips() throws -> [Clip] {
        try queue.read { db in
            try Data.fetchAll(db, sql: "SELECT payload FROM clip ORDER BY rowid DESC").map {
                try JSONDecoder().decode(Clip.self, from: $0)
            }
        }
    }

    /// Case- and accent-insensitive token prefixes. One result per recording.
    public func searchLibrary(_ query: String) throws -> [LibraryHit] {
        try queue.read { try LibraryIndex.search(query, db: $0) }
    }

    public func newJob(clip: Clip, options: TranscriptionOptions, modelPreparation: PreparationTiming? = nil) throws -> Job {
        let job = Job(id: UUID(), clipID: clip.id, options: options, duration: clip.duration,
                      checkpointVersion: TranscriptionRunner.checkpointVersion, modelPreparation: modelPreparation)
        try queue.write { db in
            try db.execute(sql: "INSERT INTO job (id, clipID, engine, payload) VALUES (?, ?, ?, ?)",
                           arguments: [job.id.uuidString, clip.id.uuidString, options.engine.rawValue, JSONEncoder().encode(job)])
        }
        return job
    }

    /// Browsing a recording should show its latest completed transcript, even if a newer
    /// run is unfinished or belongs to the other engine. Search hits open their exact run instead.
    public func preferredLibraryRun(clipID: UUID) throws -> Job? {
        let jobs = try jobs(clipID: clipID)
        return jobs.first(where: \.isComplete) ?? jobs.first { $0.nextWindow > 0 } ?? jobs.first
    }

    public func job(_ id: UUID) throws -> Job { try queue.read { try Self.readJob(id, db: $0) } }

    /// Save the title and advance the reader to the summary prompt together.
    public func acceptSuggestedTitle(jobID: UUID, title: String) throws -> (clip: Clip, job: Job) {
        try queue.write { db in
            var job = try Self.readJob(jobID, db: db)
            guard job.summaryRevision != nil else { throw JobError.missing }
            let clip = try Self.renameClip(job.clipID, to: title, db: db)
            if job.summary == nil {
                job.summary = TranscriptSummary()
                try Self.save(job, db: db)
            }
            return (clip, job)
        }
    }

    public func saveSummary(jobID: UUID, revision: Int, text: String) throws -> Job {
        try saveSummary(jobID: jobID, revision: revision, text: text, notes: nil)
    }

    public func saveSummary(jobID: UUID, revision: Int, notes: SummaryNotes) throws -> Job {
        guard !notes.points.isEmpty else { throw TranscriptSummarizer.Issue.invalidResponse }
        return try saveSummary(jobID: jobID, revision: revision, text: nil, notes: notes)
    }

    private func saveSummary(jobID: UUID, revision: Int, text: String?, notes: SummaryNotes?) throws -> Job {
        try queue.write { db in
            var job = try Self.readJob(jobID, db: db)
            // An edit may have landed while generation awaited the local model.
            guard job.summaryRevision == revision else { throw JobError.staleSummary }
            var summary = job.summary ?? TranscriptSummary()
            summary.text = text
            summary.notes = notes
            job.summary = summary
            try Self.save(job, db: db)
            return job
        }
    }

    static func invalidateSummary(jobID: UUID, db: Database) throws {
        var job = try Self.readJob(jobID, db: db)
        guard let revision = job.summaryRevision else { return }
        var summary = job.summary ?? TranscriptSummary()
        summary.revision = revision + 1
        summary.text = nil
        summary.notes = nil
        job.summary = summary
        try Self.save(job, db: db)
    }

    public func segments(jobID: UUID) throws -> [TranscriptSegment] {
        try queue.read { try Self.readSegments(jobID, db: $0) }
    }

    public func exportTranscript(jobID: UUID, as format: TranscriptFormat, includeTimes: Bool = true,
                                 speakerName: @Sendable (String?, Int) -> String = { $0.flatMap { $0.isEmpty ? "Me" : $0 } ?? "Voice \($1)" }) throws -> Data {
        let (transcript, title) = try queue.read { db in
            let job = try Self.readJob(jobID, db: db)
            let labels = try Self.readSpeakerLabels(jobID, db: db)
            let lines = try Self.readSegments(jobID, db: db).map { line in
                var line = line
                if let labels, let voice = labels.assignments[line.id], let index = labels.voices.firstIndex(of: voice) {
                    line.speaker = speakerName(labels.names[voice], index + 1)
                }
                return line
            }
            let transcript = Transcript(language: job.languages.count == 1 ? job.languages[0] : "", duration: job.duration,
                                        segments: lines, includeWords: job.options.includeWords)
            let title = format == .markdown ? try Self.readClip(job.clipID, db: db)?.displayTitle : nil
            return (transcript, title)
        }
        return try format.render(transcript, includeTimes: includeTimes, title: title)
    }

    static func originalSegments(_ jobID: UUID, db: Database) throws -> [TranscriptSegment] {
        let decoder = JSONDecoder()
        return try Data.fetchAll(db, sql: "SELECT segments FROM checkpoint WHERE jobID = ? ORDER BY ordinal",
                                 arguments: [jobID.uuidString]).flatMap {
            try decoder.decode([TranscriptSegment].self, from: $0)
        }
    }

    private static func readSegments(_ jobID: UUID, db: Database) throws -> [TranscriptSegment] {
        let rows = try Row.fetchAll(db, sql: "SELECT segmentID, text FROM segment_edit WHERE jobID = ?",
                                    arguments: [jobID.uuidString])
        let corrections: [Int: String] = Dictionary(uniqueKeysWithValues: rows.map { ($0["segmentID"], $0["text"]) })
        return try originalSegments(jobID, db: db).map { original in
            guard let text = corrections[original.id] else { return original }
            var edited = original
            edited.text = text
            edited.words = []
            edited.edited = true
            return edited
        }
    }

    func seamContext(jobID: UUID, after: Double) throws -> (saved: [TranscriptWord], deferred: [TranscriptWord]) {
        try queue.read { db in
            guard let row = try Row.fetchOne(db, sql: "SELECT segments, deferredWords FROM checkpoint WHERE jobID = ? ORDER BY ordinal DESC LIMIT 1",
                                             arguments: [jobID.uuidString]) else { return ([], []) }
            let saved = try JSONDecoder().decode([TranscriptSegment].self, from: row["segments"])
                .flatMap { $0.words ?? [] }.filter { $0.end > after }
            let deferred = try JSONDecoder().decode([TranscriptWord].self, from: row["deferredWords"])
            return (saved, deferred)
        }
    }

    func checkpoint(job: Job, segments: [TranscriptSegment], deferred: [TranscriptWord], language: String?, seconds: Double) throws -> Job {
        try queue.write { db in
            var stored = try Self.readJob(job.id, db: db)
            guard !stored.isComplete, stored.nextWindow == job.nextWindow else { throw JobError.staleCheckpoint }
            let encoder = JSONEncoder()
            try db.execute(sql: "INSERT INTO checkpoint (jobID, ordinal, segments, deferredWords) VALUES (?, ?, ?, ?)",
                           arguments: [job.id.uuidString, job.nextWindow, encoder.encode(segments), encoder.encode(deferred)])
            try LibraryIndex.add(segments: segments, jobID: job.id.uuidString, clipID: job.clipID.uuidString, db: db)
            stored.nextWindow += 1
            stored.segmentCount += segments.count
            stored.processingSeconds += seconds
            if let language, !language.isEmpty, !stored.languages.contains(language) { stored.languages.append(language) }
            try Self.save(stored, db: db)
            return stored
        }
    }

    public func beginAttempt(jobID: UUID, warmLoadSeconds: Double, warmLoadPeakFootprintBytes: UInt64?,
                             platform: BenchmarkPlatform) throws -> Job {
        try queue.write { db in
            var job = try Self.readJob(jobID, db: db)
            job.stopReason = nil
            job.attempts.append(RunAttempt(warmLoadSeconds: warmLoadSeconds,
                                           warmLoadPeakFootprintBytes: warmLoadPeakFootprintBytes, platform: platform))
            try Self.save(job, db: db)
            return job
        }
    }

    /// Save a pause independently of a decode attempt. Loading can be interrupted before inference starts.
    public func markInterrupted(jobID: UUID, reason: RunStopReason) throws -> Job {
        try queue.write { db in
            var job = try Self.readJob(jobID, db: db)
            if !job.isComplete {
                job.stopReason = reason
                try Self.save(job, db: db)
            }
            return job
        }
    }

    public func recordHealth(jobID: UUID, health: RunHealth) throws -> Job {
        try queue.write { db in
            var job = try Self.readJob(jobID, db: db)
            guard let last = job.attempts.indices.last else { throw JobError.missing }
            job.attempts[last].health = health
            try Self.save(job, db: db)
            return job
        }
    }

    private static func readJob(_ id: UUID, db: Database) throws -> Job {
        guard let data = try Data.fetchOne(db, sql: "SELECT payload FROM job WHERE id = ?", arguments: [id.uuidString])
        else { throw JobError.missing }
        return try JSONDecoder().decode(Job.self, from: data)
    }

    private static func save(_ job: Job, db: Database) throws {
        try db.execute(sql: "UPDATE job SET payload = ? WHERE id = ?",
                       arguments: [JSONEncoder().encode(job), job.id.uuidString])
    }

    private static func digest(_ url: URL) throws -> String {
        let handle = try FileHandle(forReadingFrom: url)
        defer { try? handle.close() }
        var hash = SHA256()
        while let data = try handle.read(upToCount: 1 << 20), !data.isEmpty {
            try Task.checkCancellation()
            hash.update(data: data)
        }
        return hash.finalize().map { String(format: "%02x", $0) }.joined()
    }
}
