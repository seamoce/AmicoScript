@testable import AmicoCore
import AVFoundation
import Foundation
import GRDB
import Testing

@Test func interruptionAndReopenKeepCompletedWindowsWithoutDuplicatingBoundarySpeech() async throws {
    let scratch = try makeScratch()
    defer { try? FileManager.default.removeItem(at: scratch) }
    let input = try makeWAV(in: scratch, duration: 54)
    let database = scratch.appending(path: "app-support")
    let store = try JobStore(directory: database)
    let clip = try store.importClip(from: input)
    // The original file can disappear after import, including during relaunch.
    try FileManager.default.removeItem(at: input)
    let preparation = PreparationTiming(downloadSeconds: 30, firstLoadSeconds: 3, preparedAt: Date(timeIntervalSince1970: 0))
    let platform = BenchmarkPlatform(hardware: "test-device", os: "test-os", simulator: true,
                                     lowPowerMode: false, appVersion: "test")
    let job = try store.newJob(clip: clip, options: .init(engine: .whisper, includeWords: true), modelPreparation: preparation)
    _ = try store.beginAttempt(jobID: job.id, warmLoadSeconds: 1, warmLoadPeakFootprintBytes: 120, platform: platform)
    let interruption = ScriptedDecoder(windows: [
        speech(("Ciao", 0.18, 0.6), ("border", 25.55, 26.19), ("cue", 25.9, 26.32), ("again", 26.35, 26.65)),
        nil,
    ])
    let runner = TranscriptionRunner(store: store)
    let task = Task { try await runner.run(audioURL: store.audioURL(for: clip), jobID: job.id, decoder: interruption) }
    await #expect(throws: CancellationError.self) { try await task.value }
    let paused = RunHealth(peakFootprintBytes: 140, initialThermal: "nominal", highestThermal: "fair",
                           finalThermal: "fair", initialBatteryPercent: 70, finalBatteryPercent: 69,
                           initialPower: "unplugged", finalPower: "unplugged", wallSeconds: 4, endedNormally: false)
    _ = try store.recordHealth(jobID: job.id, health: paused)
    _ = try store.markInterrupted(jobID: job.id, reason: .background)

    let relaunched = try JobStore(directory: database)
    #expect(try relaunched.clips().first?.sha256 == clip.sha256)
    let saved = try relaunched.job(job.id)
    #expect(saved.nextWindow == 1)
    #expect(saved.stopReason == .background)
    #expect(saved.completedSeconds == 26)
    #expect(!saved.isComplete)
    #expect(saved.modelPreparation?.downloadSeconds == 30)
    #expect(saved.attempts.first?.health?.finalBatteryPercent == 69)
    #expect(try relaunched.segments(jobID: job.id).map(\.text) == ["Ciao border"])
    _ = try relaunched.beginAttempt(jobID: job.id, warmLoadSeconds: 1.5, warmLoadPeakFootprintBytes: 110, platform: platform)
    let resumed = ScriptedDecoder(windows: [
        // 24 s absolute input offset. Jitter moves 'border' into this window's
        // ownership, but it overlaps the word already saved in window one.
        // 'cue' jitters in the other direction and needs the saved right context.
        speech(("border", 1.77, 2.4), ("cue", 1.8, 2.15), ("again", 2.35, 2.65), ("again", 2.8, 3.1)),
        speech(("Finally", 2.3, 3.2)),
    ])
    let done = try await TranscriptionRunner(store: relaunched).run(audioURL: relaunched.audioURL(for: clip),
                                                                    jobID: job.id, decoder: resumed)
    let segments = try relaunched.segments(jobID: job.id)
    #expect(done.isComplete)
    #expect(done.stopReason == nil)
    #expect(done.nextWindow == 3)
    #expect(done.attempts.map(\.warmLoadSeconds) == [1, 1.5])
    #expect(done.processingSeconds >= saved.processingSeconds)
    #expect(done.completedSeconds == 54)
    #expect(segments.map(\.id) == [0, 1, 2])
    #expect(segments.map(\.text) == ["Ciao border", "cue again again", "Finally"])
    #expect(segments[1].words?.map(\.start) == [25.9, 26.35, 26.8])
    #expect(segments[2].start == 52.3)
    let lengths = await resumed.lengths
    #expect(lengths == [30 * 16_000, 4 * 16_000])
}

@Test func resamplesStereoAndCommitsEmptyWindowsAsCompleted() async throws {
    let scratch = try makeScratch()
    defer { try? FileManager.default.removeItem(at: scratch) }
    let input = try makeWAV(in: scratch, duration: 2, sampleRate: 44_100, channels: 2)
    let store = try JobStore(directory: scratch.appending(path: "app-support"))
    let clip = try store.importClip(from: input)
    let job = try store.newJob(clip: clip, options: .init(engine: .parakeet, includeWords: false))
    let silent = ScriptedDecoder(windows: [DecodedWindow(segments: [])])
    let done = try await TranscriptionRunner(store: store).run(audioURL: store.audioURL(for: clip), jobID: job.id, decoder: silent)
    #expect(done.isComplete)
    #expect(done.nextWindow == 1)
    #expect(try store.segments(jobID: job.id).isEmpty)
    #expect(await silent.lengths == [32_000])
    #expect(await silent.midpoints == [0.25])
}

@Test func libraryFindsTheOriginalRecordingAndPlaybackPositionAfterRelaunch() async throws {
    let scratch = try makeScratch()
    defer { try? FileManager.default.removeItem(at: scratch) }
    let source = try makeWAV(in: scratch, duration: 40)
    let named = scratch.appending(path: "Riunione di martedì.wav")
    try FileManager.default.moveItem(at: source, to: named)
    let database = scratch.appending(path: "app-support")
    let store = try JobStore(directory: database)
    let clip = try store.importClip(from: named)
    let options = TranscriptionOptions(engine: .parakeet, includeWords: false)
    let job = try store.newJob(clip: clip, options: options)
    let decoder = ScriptedDecoder(windows: [
        speech(("Ciao", 1, 2)),
        speech(("Caffè", 5.5, 6), ("pagamento", 6, 6.7)),
    ])
    _ = try await TranscriptionRunner(store: store).run(audioURL: store.audioURL(for: clip), jobID: job.id, decoder: decoder)
    // A newer empty run in the other engine must not hide the finished take.
    _ = try store.newJob(clip: clip, options: .init(engine: .whisper, includeWords: false))
    try FileManager.default.removeItem(at: named)

    let reopened = try JobStore(directory: database)
    let hits = try reopened.searchLibrary("CAFFE pagam")
    #expect(hits.count == 1)
    let hit = try #require(hits.first)
    #expect(hit.clip.id == clip.id)
    #expect(hit.jobID == job.id)
    #expect(hit.segmentID == 1)
    #expect(hit.timestamp == 29.5)
    #expect(try LocalAudio.duration(at: reopened.audioURL(for: hit.clip)) == 40)
    let savedRunID = try #require(hit.jobID)
    let subtitles = try reopened.exportTranscript(jobID: savedRunID, as: .srt)
    #expect(String(decoding: subtitles, as: UTF8.self) == "1\n00:00:01,000 --> 00:00:02,000\nCiao\n\n2\n00:00:29,500 --> 00:00:30,700\nCaffè pagamento\n")
    #expect(try reopened.searchLibrary("martedi").first?.clip.id == clip.id)
    #expect(try reopened.preferredLibraryRun(clipID: clip.id)?.id == job.id)
    #expect(try reopened.searchLibrary("caffe inesistente").isEmpty)
}

@Test func upgradingThePoCIndexesAnExistingCheckpointWithoutRetranscribing() throws {
    let scratch = try makeScratch()
    defer { try? FileManager.default.removeItem(at: scratch) }
    let clipID = "10000000-0000-0000-0000-000000000001"
    let jobID = "20000000-0000-0000-0000-000000000001"
    // Set up the pre-library schema and its original JSON shape. Assertions only use the new public interface.
    let sqlite = Process()
    sqlite.executableURL = URL(fileURLWithPath: "/usr/bin/sqlite3")
    sqlite.arguments = [scratch.appending(path: "Jobs.sqlite").path, """
        CREATE TABLE grdb_migrations (identifier TEXT NOT NULL PRIMARY KEY);
        INSERT INTO grdb_migrations VALUES ('checkpoint-journal-v1');
        CREATE TABLE clip (id TEXT PRIMARY KEY NOT NULL, payload BLOB NOT NULL);
        CREATE TABLE job (id TEXT PRIMARY KEY NOT NULL, clipID TEXT NOT NULL REFERENCES clip(id), engine TEXT NOT NULL, payload BLOB NOT NULL);
        CREATE INDEX job_by_clip_engine ON job (clipID, engine);
        CREATE TABLE checkpoint (jobID TEXT NOT NULL REFERENCES job(id), ordinal INTEGER NOT NULL,
            segments BLOB NOT NULL, deferredWords BLOB NOT NULL, PRIMARY KEY (jobID, ordinal));
        INSERT INTO clip VALUES ('\(clipID)', CAST('{"id":"\(clipID)","name":"Riunione.wav","sha256":"legacy-example","duration":54,"fileExtension":"wav"}' AS BLOB));
        INSERT INTO job VALUES ('\(jobID)', '\(clipID)', 'parakeet', CAST('{"id":"\(jobID)","clipID":"\(clipID)","options":{"engine":"parakeet","includeWords":false},"duration":54,"checkpointVersion":1,"nextWindow":1,"segmentCount":1,"processingSeconds":2.1,"languages":[],"attempts":[]}' AS BLOB));
        INSERT INTO checkpoint VALUES ('\(jobID)', 0, CAST('[{"id":0,"start":12.5,"end":14.25,"text":"Aggiorniamo il verbale"}]' AS BLOB), CAST('[]' AS BLOB));
        """]
    try sqlite.run()
    sqlite.waitUntilExit()
    try #require(sqlite.terminationStatus == 0)

    let beta = try JobStore(directory: scratch)
    let hit = try #require(beta.searchLibrary("verbale").first)
    #expect(hit.jobID?.uuidString == jobID)
    #expect(hit.timestamp == 12.5)
    let saved = try beta.job(#require(hit.jobID))
    #expect(saved.completedSeconds == 26)
    #expect(!saved.isComplete)
}

@Test func aFinishedRecordingCanBeRecoveredAfterRelaunchAndSavedOnlyOnce() async throws {
    let scratch = try makeScratch()
    defer { try? FileManager.default.removeItem(at: scratch) }
    let database = scratch.appending(path: "app-support")
    let store = try JobStore(directory: database)
    let draft = try store.beginRecording()
    #expect(try store.pendingRecordings().isEmpty) // A reserved path isn't a recording yet.
    try writeAAC(to: draft.audioURL)

    let reopened = try JobStore(directory: database)
    let recovered = try #require(reopened.pendingRecordings().first)
    #expect(recovered.id == draft.id)
    #expect(!recovered.canResume) // Legacy single-file drafts can be saved but not appended to.
    let saved = try await reopened.saveRecording(recovered)
    let retried = try await reopened.saveRecording(recovered)
    #expect(retried.id == saved.id)
    #expect(try reopened.clips().map(\.id) == [saved.id])
    #expect(try reopened.pendingRecordings().isEmpty)
    #expect(abs(try LocalAudio.duration(at: reopened.audioURL(for: saved)) - 1) < 0.15)
}

@Test func anUnplayableInterruptedCaptureIsNotSilentlyDiscarded() async throws {
    let scratch = try makeScratch()
    defer { try? FileManager.default.removeItem(at: scratch) }
    let database = scratch.appending(path: "app-support")
    let store = try JobStore(directory: database)
    let draft = try store.beginRecording()
    let incomplete = Data([0, 0, 0, 16, 102, 116, 121, 112]) // MP4 header without finalized audio.
    try incomplete.write(to: draft.audioURL)

    let reopened = try JobStore(directory: database)
    let recovered = try #require(reopened.pendingRecordings().first)
    #expect(recovered.duration == nil)
    await #expect(throws: (any Error).self) { try await reopened.saveRecording(recovered) }
    #expect(try reopened.clips().isEmpty)
    #expect(try Data(contentsOf: recovered.audioURL) == incomplete)
    try reopened.discardRecording(recovered)
    #expect(try reopened.pendingRecordings().isEmpty)
}

@Test func pausedRecordingRecoversPlayablePartsInOrderAsOneFile() async throws {
    let scratch = try makeScratch()
    defer { try? FileManager.default.removeItem(at: scratch) }
    let database = scratch.appending(path: "app-support")
    let draft = try JobStore(directory: database).beginRecording()
    try writeAAC(to: draft.partsDirectory.appending(path: "2.m4a"), amplitude: 0.1)
    try writeAAC(to: draft.partsDirectory.appending(path: "10.m4a"), amplitude: 0.45)
    try Data([0, 0, 0, 16, 102, 116, 121, 112]).write(to: draft.partsDirectory.appending(path: "11.m4a"))

    let reopened = try JobStore(directory: database)
    let recovered = try #require(reopened.pendingRecordings().first)
    #expect(abs(try #require(recovered.duration) - 2) < 0.15)
    #expect(recovered.canResume)
    let clip = try await reopened.saveRecording(recovered)
    let url = reopened.audioURL(for: clip)
    #expect(abs(clip.duration - 2) < 0.15)
    let first = try #require(LocalAudio.waveformPeaks(at: url, seconds: 0.2...0.8, limit: 1).first)
    let second = try #require(LocalAudio.waveformPeaks(at: url, seconds: 1.2...1.8, limit: 1).first)
    #expect(first > 0.05 && second > first * 2)
    #expect(try reopened.clips().map(\.id) == [draft.id])
    #expect(try reopened.pendingRecordings().isEmpty)
    #expect(!FileManager.default.fileExists(atPath: draft.partsDirectory.path))
}

@Test func sharedReceiptCanBeReplayedWithoutDuplicatingTheRecording() throws {
    let scratch = try makeScratch()
    defer { try? FileManager.default.removeItem(at: scratch) }
    let source = try makeWAV(in: scratch, duration: 2)
    let database = scratch.appending(path: "app-support")
    let id = UUID()
    let first = try JobStore(directory: database).importClip(from: source, id: id)
    let reopened = try JobStore(directory: database)
    try FileManager.default.removeItem(at: source)
    let retried = try reopened.importClip(from: source, id: id)
    #expect(first.id == id && retried.id == id)
    #expect(try reopened.clips().map(\.id) == [id])
    #expect(FileManager.default.fileExists(atPath: reopened.audioURL(for: retried).path))
}

private func writeAAC(to url: URL, amplitude: Float = 0.1) throws {
    let settings: [String: Any] = [AVFormatIDKey: kAudioFormatMPEG4AAC, AVSampleRateKey: 44_100, AVNumberOfChannelsKey: 1]
    let file = try AVAudioFile(forWriting: url, settings: settings)
    let buffer = try #require(AVAudioPCMBuffer(pcmFormat: file.processingFormat, frameCapacity: 44_100))
    buffer.frameLength = 44_100
    let samples = try #require(buffer.floatChannelData?[0])
    for i in 0..<44_100 { samples[i] = i % 64 < 32 ? amplitude : -amplitude }
    try file.write(from: buffer)
}

@Test func organizingAndDeletingARecordingKeepsOtherAudioAndDraftsIntact() throws {
    let scratch = try makeScratch()
    defer { try? FileManager.default.removeItem(at: scratch) }
    let source = try makeWAV(in: scratch, duration: 2)
    let database = scratch.appending(path: "app-support")
    let store = try JobStore(directory: database)
    let first = try store.importClip(from: source)
    let second = try store.importClip(from: source)
    let draft = try store.beginRecording()
    try writeAAC(to: draft.audioURL)
    let work = try store.createFolder("Lavoro")
    try store.renameClip(first.id, to: "Verbale caffè")
    try store.moveClips([first.id, second.id], to: work.id)
    try store.addTag(" #Da Rivedere ", to: [first.id, second.id])
    try store.addTag("DA-RIVEDERE", to: [first.id])
    try store.moveClips([second.id], to: nil)

    let reopened = try JobStore(directory: database)
    let library = try reopened.librarySnapshot()
    let named = try #require(library.recordings.first { $0.id == first.id })
    #expect(named.folderID == work.id)
    #expect(named.tags == ["da-rivedere"])
    #expect(named.clip.createdAt != nil)
    #expect(try reopened.searchLibrary("verbale caffe").map(\.id) == [first.id])
    #expect(library.recordings.first { $0.id == second.id }?.folderID == nil)
    try reopened.deleteClips([first.id])
    #expect(try reopened.searchLibrary("verbale").isEmpty)
    #expect(try reopened.librarySnapshot().recordings.map(\.id) == [second.id])
    #expect(!FileManager.default.fileExists(atPath: reopened.audioURL(for: first).path))
    #expect(FileManager.default.fileExists(atPath: reopened.audioURL(for: second).path))
    #expect(try reopened.pendingRecordings().map(\.id) == [draft.id])
}

@Test func deletingFolderAndTagKeepsRecordingsTranscriptsAndOtherLabels() async throws {
    let scratch = try makeScratch()
    defer { try? FileManager.default.removeItem(at: scratch) }
    let directory = scratch.appending(path: "app-support")
    let store = try JobStore(directory: directory)
    let source = try makeWAV(in: scratch, duration: 2)
    let first = try store.importClip(from: source)
    let second = try store.importClip(from: source)
    let work = try store.createFolder("Work")
    let personal = try store.createFolder("Personal")
    try store.moveClips([first.id], to: work.id)
    try store.moveClips([second.id], to: personal.id)
    try store.addTag("meeting", to: [first.id, second.id])
    try store.addTag("keep", to: [first.id])
    let job = try store.newJob(clip: first, options: .init(engine: .whisper, includeWords: false))
    _ = try await TranscriptionRunner(store: store).run(audioURL: store.audioURL(for: first), jobID: job.id,
                                                        decoder: ScriptedDecoder(windows: [speech(("Riunione", 0.1, 0.6))]))

    try store.deleteFolder(work.id)
    try store.deleteTag("meeting")

    let reopened = try JobStore(directory: directory)
    let library = try reopened.librarySnapshot()
    #expect(library.folders == [personal])
    let unfiled = try #require(library.recordings.first { $0.id == first.id })
    let filed = try #require(library.recordings.first { $0.id == second.id })
    #expect(unfiled.folderID == nil)
    #expect(unfiled.tags == ["keep"])
    #expect(filed.folderID == personal.id)
    #expect(filed.tags.isEmpty)
    #expect(try reopened.segments(jobID: job.id).first?.text == "Riunione")
    #expect(FileManager.default.fileExists(atPath: reopened.audioURL(for: first).path))
    #expect(FileManager.default.fileExists(atPath: reopened.audioURL(for: second).path))
    #expect(try reopened.createFolder("Work").id != work.id)
    try reopened.addTag("meeting", to: [second.id])
    #expect(try reopened.librarySnapshot().recordings.filter { $0.tags.contains("meeting") }.map(\.id) == [second.id])
}

@Test func editingAnExistingTranscriptInvalidatesItsInFlightFirstSummary() async throws {
    let scratch = try makeScratch()
    defer { try? FileManager.default.removeItem(at: scratch) }
    let store = try JobStore(directory: scratch.appending(path: "app-support"))
    let clip = try store.importClip(from: makeWAV(in: scratch, duration: 2))
    let job = try store.newJob(clip: clip, options: .init(engine: .whisper, includeWords: false))
    let done = try await TranscriptionRunner(store: store).run(audioURL: store.audioURL(for: clip), jobID: job.id,
                                                               decoder: ScriptedDecoder(windows: [speech(("Riunione", 0.1, 0.6))]))
    let revision = try #require(done.summaryRevision)
    try store.correctSegment(jobID: job.id, segmentID: 0, text: "Appuntamento")
    #expect(throws: JobError.staleSummary) { try store.saveSummary(jobID: job.id, revision: revision, text: "Una riunione.") }
    #expect(try store.job(job.id).summary?.text == nil)
}

@Test func acceptingSuggestedTitleMovesToSummaryOnlyForThatTranscriptVersion() async throws {
    let scratch = try makeScratch()
    defer { try? FileManager.default.removeItem(at: scratch) }
    let directory = scratch.appending(path: "app-support")
    let store = try JobStore(directory: directory)
    let clip = try store.importClip(from: makeWAV(in: scratch, duration: 2))
    let options = TranscriptionOptions(engine: .whisper, includeWords: false)
    let job = try store.newJob(clip: clip, options: options)
    let otherVersion = try store.newJob(clip: clip, options: options)
    #expect(throws: JobError.missing) { try store.acceptSuggestedTitle(jobID: job.id, title: "Too early") }
    _ = try await TranscriptionRunner(store: store).run(audioURL: store.audioURL(for: clip), jobID: job.id,
                                                        decoder: ScriptedDecoder(windows: [speech(("Riunione", 0.1, 0.6))]))
    try store.renameClip(clip.id, to: "Manual title")
    #expect(try store.job(job.id).summary == nil)
    #expect(try store.job(job.id).summaryRevision == 0)
    #expect(throws: JobError.staleSummary) { try store.saveSummary(jobID: otherVersion.id, revision: 0, text: "Not complete") }

    let accepted = try store.acceptSuggestedTitle(jobID: job.id, title: "Titolo suggerito")
    #expect(accepted.clip.displayTitle == "Titolo suggerito")
    let revision = try #require(accepted.job.summary?.revision)
    #expect(accepted.job.summary?.text == nil)
    _ = try store.saveSummary(jobID: job.id, revision: revision, text: "Una riunione.")

    let reopened = try JobStore(directory: directory)
    #expect(try reopened.clips().first?.displayTitle == "Titolo suggerito")
    #expect(try reopened.job(job.id).summary?.text == "Una riunione.")
    #expect(try reopened.job(otherVersion.id).summary == nil)
    try reopened.correctSegment(jobID: job.id, segmentID: 0, text: "Riunione")
    #expect(try reopened.job(job.id).summary?.text == "Una riunione.")

    let notes = try await TranscriptSummarizer.summarize(reopened.segments(jobID: job.id)) { _ in
        "- Riunione di lavoro"
    }
    _ = try reopened.saveSummary(jobID: job.id, revision: revision, notes: notes)
    let persisted = try #require(JobStore(directory: directory).job(job.id).summary)
    #expect(persisted.notes == notes)
    #expect(persisted.text == nil)
    #expect(persisted.hasContent)

    try reopened.correctSegment(jobID: job.id, segmentID: 0, text: "Appuntamento")
    let edited = try #require(reopened.job(job.id).summary)
    #expect(!edited.hasContent)
    #expect(edited.notes == nil)
    #expect(throws: JobError.staleSummary) { try reopened.saveSummary(jobID: job.id, revision: revision, notes: notes) }
    #expect(try reopened.saveSummary(jobID: job.id, revision: edited.revision, text: "Un appuntamento.").summary?.text == "Un appuntamento.")
}

@Test func correctingALineUpdatesSearchAndExportsWithoutMovingTheAudio() async throws {
    let scratch = try makeScratch()
    defer { try? FileManager.default.removeItem(at: scratch) }
    let source = try makeWAV(in: scratch, duration: 5)
    let database = scratch.appending(path: "app-support")
    let store = try JobStore(directory: database)
    let clip = try store.importClip(from: source)
    let job = try store.newJob(clip: clip, options: .init(engine: .parakeet, includeWords: true))
    let decoder = ScriptedDecoder(windows: [speech(("appunto", 1.125, 2.5))])
    _ = try await TranscriptionRunner(store: store).run(audioURL: store.audioURL(for: clip), jobID: job.id, decoder: decoder)
    try store.correctSegment(jobID: job.id, segmentID: 0, text: "Appuntamento a Milano")

    let reopened = try JobStore(directory: database)
    let hit = try #require(reopened.searchLibrary("milano").first)
    #expect(hit.timestamp == 1.125)
    #expect(try reopened.searchLibrary("appunto").isEmpty)
    let export = try reopened.exportTranscript(jobID: job.id, as: .json)
    let line = try #require(JSONDecoder().decode(Transcript.self, from: export).segments.first)
    #expect(line.start == 1.125)
    #expect(line.words == [])
    #expect(line.edited == true)
    let text = try reopened.exportTranscript(jobID: job.id, as: .txt, includeTimes: false)
    #expect(String(decoding: text, as: UTF8.self) == "Appuntamento a Milano")

    try reopened.renameClip(clip.id, to: "Verbale [caffè]")
    let markdown = try reopened.exportTranscript(jobID: job.id, as: .markdown)
    #expect(String(decoding: markdown, as: UTF8.self) == "# Verbale \\[caffè\\]\n\n`00:00:01.125` Appuntamento a Milano\n")
    let untimed = try reopened.exportTranscript(jobID: job.id, as: .markdown, includeTimes: false)
    #expect(String(decoding: untimed, as: UTF8.self) == "# Verbale \\[caffè\\]\n\nAppuntamento a Milano\n")

    try reopened.correctSegment(jobID: job.id, segmentID: 0, text: nil)
    #expect(try reopened.searchLibrary("milano").isEmpty)
    #expect(try reopened.segments(jobID: job.id).first?.words?.first?.word == "appunto")
}

@Test func desktopJSONRoundTripsSpeakerAndOptionalWordProbability() throws {
    let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
        .deletingLastPathComponent().deletingLastPathComponent()
    let fixture = try Data(contentsOf: root.appending(path: "Fixtures/desktop-transcript.json"))
    let transcript = try JSONDecoder().decode(Transcript.self, from: fixture)
    #expect(transcript.numSegments == 2)
    #expect(transcript.segments.first?.speaker == "SPEAKER_00")
    #expect(transcript.segments.first?.words?.last?.probability == nil)
    let generated = Transcript(language: "", duration: 27.1, segments: transcript.segments, includeWords: true)
    let reencoded = try JSONEncoder().encode(generated)
    let object = try #require(JSONSerialization.jsonObject(with: reencoded) as? NSDictionary)
    let original = try #require(JSONSerialization.jsonObject(with: fixture) as? NSDictionary)
    #expect(object == original)
    let withoutWords = Transcript(language: "", duration: 27.1, segments: transcript.segments, includeWords: false)
    #expect(withoutWords.segments.allSatisfy { $0.words == [] })
}

@Test func waveformUsesRealPeaksAndPreservesTheRequestedTimeRange() throws {
    let scratch = try makeScratch()
    defer { try? FileManager.default.removeItem(at: scratch) }
    let url = scratch.appending(path: "peaks.wav")
    let format = try #require(AVAudioFormat(standardFormatWithSampleRate: 16_000, channels: 2))
    let buffer = try #require(AVAudioPCMBuffer(pcmFormat: format, frameCapacity: 32_000))
    buffer.frameLength = 32_000
    let samples = try #require(buffer.floatChannelData)
    for i in 0..<32_000 {
        let level: Float = i < 16_000 ? 0 : (i < 24_000 ? 0.25 : 0.75)
        samples[0][i] = level
        samples[1][i] = -level // Opposite phases must not cancel in the displayed peaks.
    }
    do { try AVAudioFile(forWriting: url, settings: format.settings).write(from: buffer) }

    #expect(try LocalAudio.waveformPeaks(at: url, limit: 4) == [0, 0, 0.25, 0.75])
    #expect(try LocalAudio.waveformPeaks(at: url, seconds: 1...2, limit: 2) == [0.25, 0.75])
    #expect(try LocalAudio.waveformPeaks(at: url, seconds: 3...4, limit: 4).isEmpty)
}

@Test func speakerOverlapMergeAndRerunPreserveExplicitEdits() throws {
    let lines = [TranscriptSegment(id: 1, start: 0, end: 3, text: "One"),
                 TranscriptSegment(id: 2, start: 3, end: 6, text: "Two"),
                 TranscriptSegment(id: 3, start: 11, end: 12, text: "Gap")]
    let turns = [VoiceTurn(start: 0, end: 4, voice: "a"), VoiceTurn(start: 2, end: 10, voice: "b")]
    var result = try #require(SpeakerLabels.build(turns: turns, lines: lines, people: ["Ada"]))
    let a = result.voices[0], b = result.voices[1]
    #expect(result.assignments == [1: a, 2: b])
    let tie = try #require(SpeakerLabels.build(turns: turns, lines: [.init(id: 7, start: 2, end: 4, text: "Tie")], people: nil))
    #expect(tie.assignments[7] == tie.voices.first)
    #expect(result.sample(b) == VoiceTurn(start: 4, end: 9, voice: b))
    #expect(SpeakerLabels.build(turns: Array(turns.prefix(1)), lines: lines, people: nil) == nil)
    result.name(b, as: "")
    #expect(result.names == [a: "Ada", b: ""])
    result.reassign(lines[0], to: b)
    result.confirmed = true
    let changed = try #require(SpeakerLabels.build(turns: turns.map { VoiceTurn(start: $0.start, end: $0.end, voice: "new-" + $0.voice) },
        lines: lines.map { var line = $0; line.id += 100; return line }, people: nil, previous: result))
    #expect(changed.confirmed)
    #expect(changed.assignments[101] == b)
    var merged = changed
    merged.merge(b, into: a)
    #expect(merged.voices == [a])
    #expect(merged.assignments == [101: a, 102: a])
    #expect(merged.names == [a: "Ada"])
}

@Test func speakerLabelsPersistWithCorrectionsAndReachAllExports() async throws {
    let scratch = try makeScratch()
    defer { try? FileManager.default.removeItem(at: scratch) }
    let directory = scratch.appending(path: "app-support")
    let store = try JobStore(directory: directory)
    let clip = try store.importClip(from: makeWAV(in: scratch, duration: 12))
    try store.savePeople(clipID: clip.id, names: ["Ada"])
    let job = try store.newJob(clip: clip, options: .init(engine: .whisper, includeWords: false))
    _ = try await TranscriptionRunner(store: store).run(audioURL: store.audioURL(for: clip), jobID: job.id,
        decoder: ScriptedDecoder(windows: [speech(("First.", 0.1, 0.6), ("Answer.", 6, 8))]))
    let lines = try store.segments(jobID: job.id)
    let first = try #require(lines.first)
    let result = try store.applySpeakerTurns([.init(start: 0, end: 4, voice: "a"), .init(start: 5, end: 10, voice: "b")],
        jobID: job.id, clipID: clip.id, people: ["Ada"])
    var labels = try #require(result)
    labels.reassign(first, to: labels.voices[1])
    labels.confirmed = true
    try store.saveSpeakerLabels(jobID: job.id, labels: labels)
    try store.correctSegment(jobID: job.id, segmentID: first.id, text: "Corrected.")
    let reopened = try JobStore(directory: directory)
    #expect(try reopened.people(clipID: clip.id) == ["Ada"])
    #expect(try reopened.speakerLabels(jobID: job.id) == labels)
    #expect(try reopened.segments(jobID: job.id).first?.text == "Corrected.")
    for format in [TranscriptFormat.txt, .markdown, .srt] {
        let rendered = try String(decoding: reopened.exportTranscript(jobID: job.id, as: format), as: UTF8.self)
        #expect(rendered.contains("Ada") && rendered.contains("Corrected."))
    }
    try reopened.deleteClips([clip.id])
    #expect(try reopened.speakerLabels(jobID: job.id) == nil)
    #expect(try reopened.people(clipID: clip.id) == nil)
}

@Test func migratingExistingLibraryKeepsATransactionalOnDeviceSnapshot() async throws {
    let scratch = try makeScratch()
    defer { try? FileManager.default.removeItem(at: scratch) }
    let directory = scratch.appending(path: "app-support")
    let old = try JobStore(directory: directory)
    let clip = try old.importClip(from: makeWAV(in: scratch, duration: 12))
    let job = try old.newJob(clip: clip, options: .init(engine: .whisper, includeWords: false))
    _ = try await TranscriptionRunner(store: old).run(audioURL: old.audioURL(for: clip), jobID: job.id,
        decoder: ScriptedDecoder(windows: [speech(("Old text.", 0.1, 0.6))]))
    try old.correctSegment(jobID: job.id, segmentID: 0, text: "Old correction.")
    try await old.queue.write { db in
        try db.execute(sql: """
            DROP TABLE job_speakers;
            DROP TABLE clip_people;
            DELETE FROM grdb_migrations WHERE identifier = 'speaker-labels-v1';
            """)
    }
    let current = try JobStore(directory: directory)
    #expect(try current.segments(jobID: job.id).first?.text == "Old correction.")
    #expect(FileManager.default.fileExists(atPath: current.audioURL(for: clip).path))
    let snapshot = try DatabaseQueue(path: directory.appending(path: "Jobs-before-speakers.sqlite").path,
        configuration: { var config = Configuration(); config.readonly = true; return config }())
    let state = try await snapshot.read { db in
        (try String.fetchOne(db, sql: "PRAGMA quick_check"),
         try String.fetchOne(db, sql: "SELECT text FROM segment_edit"),
         try Int.fetchOne(db, sql: "SELECT COUNT(*) FROM clip"),
         try db.tableExists("job_speakers"))
    }
    #expect(state.0 == "ok")
    #expect(state.1 == "Old correction.")
    #expect(state.2 == 1)
    #expect(!state.3)
}

@Test func deletingPreMigrationRecordingDoesNotRetainItInSpeakerSnapshot() async throws {
    let scratch = try makeScratch()
    defer { try? FileManager.default.removeItem(at: scratch) }
    let directory = scratch.appending(path: "app-support")
    let old = try JobStore(directory: directory)
    let source = try makeWAV(in: scratch, duration: 12)
    let removed = try old.importClip(from: source)
    let retained = try old.importClip(from: source)
    let options = TranscriptionOptions(engine: .whisper, includeWords: false)
    let removedJob = try old.newJob(clip: removed, options: options)
    let retainedJob = try old.newJob(clip: retained, options: options)
    for (clip, job, correction) in [(removed, removedJob, "blueclock"), (retained, retainedJob, "greenkey")] {
        _ = try await TranscriptionRunner(store: old).run(audioURL: old.audioURL(for: clip), jobID: job.id,
            decoder: ScriptedDecoder(windows: [speech(("Synthetic text.", 0.1, 0.6))]))
        try old.correctSegment(jobID: job.id, segmentID: 0, text: correction)
    }
    try await old.queue.write { db in
        try db.execute(sql: """
            DROP TABLE job_speakers;
            DROP TABLE clip_people;
            DELETE FROM grdb_migrations WHERE identifier = 'speaker-labels-v1';
            """)
    }

    let current = try JobStore(directory: directory)
    let snapshotURL = directory.appending(path: "Jobs-before-speakers.sqlite")
    let files = FileManager.default
    let snapshotURLBeforeDelete = files.fileExists(atPath: snapshotURL.path)
    try #require(snapshotURLBeforeDelete)
    do {
        let snapshot = try DatabaseQueue(path: snapshotURL.path,
            configuration: { var config = Configuration(); config.readonly = true; return config }())
        let corrections = try await snapshot.read { db in
            try String.fetchAll(db, sql: "SELECT text FROM segment_edit ORDER BY text")
        }
        try #require(corrections == ["blueclock", "greenkey"])
    }
    try #require(!current.searchLibrary("blueclock").isEmpty)
    try #require(files.fileExists(atPath: current.audioURL(for: removed).path))

    try current.deleteClips([UUID()])
    #expect(files.fileExists(atPath: snapshotURL.path))
    try current.deleteClips([removed.id])
    let reopened = try JobStore(directory: directory)
    #expect(try reopened.clips().map(\.id) == [retained.id])
    #expect(try reopened.searchLibrary("blueclock").isEmpty)
    #expect(!files.fileExists(atPath: reopened.audioURL(for: removed).path))
    #expect(try reopened.segments(jobID: retainedJob.id).first?.text == "greenkey")
    #expect(files.fileExists(atPath: reopened.audioURL(for: retained).path))

    #expect(!files.fileExists(atPath: snapshotURL.path))
    // If retirement failed, report exactly what was retained in the copy.
    if files.fileExists(atPath: snapshotURL.path) {
        let snapshot = try DatabaseQueue(path: snapshotURL.path,
            configuration: { var config = Configuration(); config.readonly = true; return config }())
        let deletedRows = try await snapshot.read { db in
            try Int.fetchOne(db, sql: """
                SELECT (SELECT COUNT(*) FROM clip WHERE id = ?)
                     + (SELECT COUNT(*) FROM job WHERE clipID = ? OR id = ?)
                     + (SELECT COUNT(*) FROM segment_edit WHERE jobID = ? OR text = ?)
                     + (SELECT COUNT(*) FROM checkpoint WHERE jobID = ?)
                """, arguments: [removed.id.uuidString, removed.id.uuidString, removedJob.id.uuidString,
                                 removedJob.id.uuidString, "blueclock", removedJob.id.uuidString])
        }
        #expect(deletedRows == 0, "The migration snapshot still retains the deleted recording or its transcript.")
    }
}

@Test func reopeningRetiresSpeakerSnapshotLeftByAnOlderDeletion() async throws {
    let scratch = try makeScratch()
    defer { try? FileManager.default.removeItem(at: scratch) }
    let directory = scratch.appending(path: "app-support")
    let old = try JobStore(directory: directory)
    let source = try makeWAV(in: scratch, duration: 2)
    let removed = try old.importClip(from: source)
    let retained = try old.importClip(from: source)
    try await old.queue.write { db in
        try db.execute(sql: """
            DROP TABLE job_speakers;
            DROP TABLE clip_people;
            DELETE FROM grdb_migrations WHERE identifier = 'speaker-labels-v1';
            """)
    }

    let current = try JobStore(directory: directory)
    let snapshotURL = directory.appending(path: "Jobs-before-speakers.sqlite")
    try #require(FileManager.default.fileExists(atPath: snapshotURL.path))
    // Emulate the old implementation: it removed the active row, not the snapshot.
    try await current.queue.write { db in
        try db.execute(sql: "DELETE FROM clip WHERE id = ?", arguments: [removed.id.uuidString])
    }
    let reopened = try JobStore(directory: directory)
    #expect(!FileManager.default.fileExists(atPath: snapshotURL.path))
    #expect(try reopened.clips().map(\.id) == [retained.id])
    #expect(FileManager.default.fileExists(atPath: reopened.audioURL(for: retained).path))
}

private func makeScratch() throws -> URL {
    let root = FileManager.default.homeDirectoryForCurrentUser.appending(path: "dev/agents/scratch/amicoscript-mobile/tests")
    let url = root.appending(path: UUID().uuidString)
    try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
    return url
}

private func makeWAV(in scratch: URL, duration: Int, sampleRate: Double = 16_000, channels: UInt32 = 1) throws -> URL {
    let input = scratch.appending(path: "input.wav")
    let format = try #require(AVAudioFormat(standardFormatWithSampleRate: sampleRate, channels: channels))
    let framesPerSecond = AVAudioFrameCount(sampleRate)
    let samples = try #require(AVAudioPCMBuffer(pcmFormat: format, frameCapacity: framesPerSecond))
    let file = try AVAudioFile(forWriting: input, settings: format.settings)
    samples.frameLength = framesPerSecond
    for channel in 0..<Int(channels) {
        let values = try #require(samples.floatChannelData?[channel])
        for frame in 0..<Int(framesPerSecond) { values[frame] = channel == 0 ? 0.5 : 0 }
    }
    for _ in 0..<duration { try file.write(from: samples) }
    return input
}

private actor ScriptedDecoder: WindowDecoder {
    var windows: [DecodedWindow?]
    var lengths: [Int] = []
    var midpoints: [Float] = []

    init(windows: [DecodedWindow?]) { self.windows = windows }

    func decode(_ samples: [Float]) async throws -> DecodedWindow {
        lengths.append(samples.count)
        midpoints.append((samples[samples.count / 2] * 1000).rounded() / 1000)
        let window = windows.removeFirst()
        if let window { return window }
        // Simulate cancellation landing while native inference is in progress.
        withUnsafeCurrentTask { $0?.cancel() }
        try Task.checkCancellation()
        throw CancellationError()
    }
}

private func speech(_ input: (String, Double, Double)...) -> DecodedWindow {
    let words = input.map { TranscriptWord(word: $0.0, start: $0.1, end: $0.2) }
    return DecodedWindow(segments: [TranscriptSegment(start: words.first!.start, end: words.last!.end,
                                                      text: words.map(\.word).joined(separator: " "), words: words)],
                         language: "it")
}
