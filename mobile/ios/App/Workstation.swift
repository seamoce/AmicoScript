import AmicoCore
import AVFoundation
import Foundation
import Network
import Observation
import UIKit

@MainActor @Observable
final class Workstation {
    enum Phase: Equatable {
        case idle, importing, requestingMicrophone, recording, savingRecording
        case downloading(Double), firstLoad, warmLoad, transcribing, pausing
        case speakerDownload(Double), speakerProbe, separatingVoices
    }

    enum PreparationOutcome: Equatable {
        case ready, cancelled, offline, failed(String)
    }

    private(set) var preparationOutcome: PreparationOutcome?
    private(set) var phase: Phase = .idle
    private(set) var clips: [Clip] = []
    private(set) var clip: Clip?
    private(set) var engine: Engine = .whisper
    private(set) var setup: ModelSetup?
    private(set) var runs: [Job] = []
    private(set) var job: Job?
    private(set) var segments: [TranscriptSegment] = []
    private(set) var speakers: SpeakerLabels?
    /// Bookmarks and notes of the open recording, in time order. They belong to the clip, not to a run.
    private(set) var moments: [ClipMoment] = []
    private(set) var speakerReady = false
    @ObservationIgnored private var speakerModel: SpeakerModel?
    #if DIARIZATION_VALIDATION
    private(set) var speakerMeasurement: RunHealth?
    #endif
    private(set) var pendingRecordings: [RecordingDraft] = []
    private(set) var unreadableShares: [SharedAudioInbox.Entry] = []
    private(set) var titleSuggestions: [UUID: String] = [:]
    private(set) var library: LibrarySnapshot?
    enum RecordingPause { case user, interruption }

    private(set) var microphonePermissionDenied = false
    private(set) var recordingPause: RecordingPause?
    var recordingPaused: Bool { recordingPause != nil }
    var includeWords = false
    var notice: String?
    var error: String?

    @ObservationIgnored private var store: JobStore?
    @ObservationIgnored private var models: ModelFiles?
    @ObservationIgnored private var operation: Task<Void, Never>?
    @ObservationIgnored private var operationID: UUID?
    @ObservationIgnored private var activeRunID: UUID?
    @ObservationIgnored private let storage = LocalStorageWorker()
    @ObservationIgnored private let microphone = MicrophoneCapture()
    @ObservationIgnored private let recordingActivity = RecordingLiveActivity()
    @ObservationIgnored private var discardCapture = false
    @ObservationIgnored private var resumeCaptureOnForeground = false
    @ObservationIgnored private var seenShares: Set<UUID> = []
    @ObservationIgnored private var requestedTitles: Set<UUID> = []

    var audioURL: URL? { clip.flatMap { store?.audioURL(for: $0) } }
    var busy: Bool { phase != .idle }
    var available: Bool { store != nil }
    var keepsDisplayAwake: Bool {
        switch phase {
        case .warmLoad, .transcribing, .separatingVoices, .speakerDownload, .speakerProbe: true
        default: false
        }
    }

    init() {
        do {
            let base = try FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask,
                                                   appropriateFor: nil, create: true).appending(path: "AmicoScript")
            let store = try JobStore(directory: base)
            self.store = store
            models = ModelFiles(root: base.appending(path: "Models"))
            let speakerPack = SpeakerModel(root: base.appending(path: "Models"))
            speakerModel = speakerPack
            speakerReady = speakerPack.ready
            refreshLibrary()
            pendingRecordings = try store.pendingRecordings()
            engine = Engine(rawValue: UserDefaults.standard.string(forKey: "lastEngine") ?? "") ?? .whisper
            clip = clips.first { $0.id.uuidString == UserDefaults.standard.string(forKey: "lastClip") } ?? clips.first
            restoreSelection()
        } catch { self.error = error.localizedDescription }
    }

    var hasPreparedModel: Bool { Engine.allCases.contains { modelSetup($0) != nil } }

    func modelSetup(_ engine: Engine) -> ModelSetup? { models?.setup(engine) }

    func versions() -> [Job] {
        guard let clip, let store else { return [] }
        do { return try store.jobs(clipID: clip.id) }
        catch { self.error = error.localizedDescription; return [] }
    }

    func openVersion(_ version: Job) {
        guard !busy, clip?.id == version.clipID else { return }
        selectEngine(version.options.engine)
        if let latest = runs.first(where: { $0.id == version.id }) { selectRun(latest) }
    }

    @discardableResult
    func rename(_ id: UUID, to title: String) throws -> Clip {
        let updated = try requireStore().renameClip(id, to: title)
        if clip?.id == id { clip = updated }
        refreshLibrary()
        return updated
    }

    func createFolder(_ name: String) throws {
        try requireStore().createFolder(name)
        refreshLibrary()
    }

    func deleteFolder(_ id: UUID) throws {
        try requireStore().deleteFolder(id)
        refreshLibrary()
    }

    func move(_ recordings: Set<UUID>, to folder: UUID?) throws {
        try requireStore().moveClips(recordings, to: folder)
        refreshLibrary()
    }

    func addTag(_ name: String, to recordings: Set<UUID>) throws {
        try requireStore().addTag(name, to: recordings)
        refreshLibrary()
    }

    func removeTag(_ name: String, from id: UUID) throws {
        try requireStore().removeTag(name, from: id)
        refreshLibrary()
    }

    func deleteTag(_ name: String) throws {
        try requireStore().deleteTag(name)
        refreshLibrary()
    }

    func delete(_ recordings: Set<UUID>) throws {
        try requireStore().deleteClips(recordings)
        refreshLibrary()
        if let clip, recordings.contains(clip.id) {
            self.clip = nil
            UserDefaults.standard.removeObject(forKey: "lastClip")
            restoreSelection()
        }
    }

    func correct(_ segment: TranscriptSegment, text: String?) throws {
        guard let job else { throw JobError.missing }
        let store = try requireStore()
        try store.correctSegment(jobID: job.id, segmentID: segment.id, text: text)
        selectRun(try store.job(job.id))
        refreshLibrary()
    }

    func people(for id: UUID) -> [String]? { try? store?.people(clipID: id) }

    func savePeople(_ names: [String], for id: UUID) throws {
        try requireStore().savePeople(clipID: id, names: names)
    }

    /// Save a bookmark or note. One with neither left is deleted.
    func saveMoment(_ moment: ClipMoment) throws {
        guard clip?.id == moment.clipID else { throw JobError.missing }
        try requireStore().saveMoment(moment)
        loadMoments()
    }

    private func loadMoments() {
        guard let clip, let store else { moments = []; return }
        do { moments = try store.moments(clipID: clip.id) }
        catch { moments = []; self.error = error.localizedDescription }
    }

    func saveSpeakers(_ labels: SpeakerLabels) throws {
        guard let job else { throw JobError.missing }
        try requireStore().saveSpeakerLabels(jobID: job.id, labels: labels)
        speakers = labels
    }

    func prepareSpeakers() {
        guard let speakerModel else { return }
        perform(.speakerDownload(0)) { id in
            try await speakerModel.install { value in
                Task { @MainActor in
                    guard self.operationID == id, case let .speakerDownload(old) = self.phase else { return }
                    self.phase = .speakerDownload(max(value, old))
                }
            } probing: {
                Task { @MainActor in
                    if self.operationID == id, case .speakerDownload = self.phase { self.phase = .speakerProbe }
                }
            }
            self.speakerReady = speakerModel.ready
        }
    }

    func removeSpeakers() {
        guard !busy, let speakerModel else { return }
        do { try speakerModel.remove() } catch { self.error = error.localizedDescription }
        speakerReady = speakerModel.ready
    }

    func separateVoices() {
        guard let clip, let job, job.isComplete, let store, speakerReady, !segments.isEmpty else { return }
        perform(.separatingVoices) { _ in try await self.labelVoices(clip: clip, jobID: job.id, store: store) }
    }

    private func labelVoices(clip: Clip, jobID: UUID, store: JobStore) async throws {
        guard let speakerModel, speakerReady, !segments.isEmpty else { return }
        phase = .separatingVoices
        let people = try store.people(clipID: clip.id)
        #if DIARIZATION_VALIDATION
        speakerMeasurement = nil
        let meter = RunMeter()
        defer { meter.stop() }
        #endif
        do {
            let turns = try await speakerModel.process(store.audioURL(for: clip), count: people.map { $0.count + 1 })
            try Task.checkCancellation()
            speakers = try store.applySpeakerTurns(turns, jobID: jobID, clipID: clip.id, people: people)
        } catch {
            try Task.checkCancellation()
            self.error = ui("Couldn’t separate the voices. The transcript is saved.")
            return
        }
        #if DIARIZATION_VALIDATION
        speakerMeasurement = meter.snapshot(complete: true)
        #endif
    }

    private func requireStore() throws -> JobStore {
        guard !busy, let store else { throw JobError.missing }
        return store
    }

    private func refreshLibrary() {
        guard let store else { return }
        do {
            let snapshot = try store.librarySnapshot()
            library = snapshot
            clips = snapshot.recordings.map(\.clip)
        } catch { if self.error == nil { self.error = error.localizedDescription } }
    }

    func selectEngine(_ engine: Engine) {
        guard !busy else { return }
        self.engine = engine
        UserDefaults.standard.set(engine.rawValue, forKey: "lastEngine")
        restoreSelection()
    }

    private func useClip(_ clip: Clip) {
        self.clip = clip
        UserDefaults.standard.set(clip.id.uuidString, forKey: "lastClip")
        restoreSelection()
    }

    private func restoreSelection() {
        setup = models?.setup(engine)
        loadMoments()
        do {
            runs = try clip.flatMap { try store?.jobs(clipID: $0.id).filter { $0.options.engine == engine } } ?? []
            selectRun(runs.first)
        } catch {
            runs = []
            selectRun(nil)
            self.error = error.localizedDescription
        }
    }

    func selectRun(_ job: Job?) {
        self.job = job
        segments = []
        speakers = nil
        if let job {
            includeWords = job.options.includeWords
            do {
                segments = try store?.segments(jobID: job.id) ?? []
                speakers = try store?.speakerLabels(jobID: job.id)
            }
            catch { self.error = error.localizedDescription }
        }
    }

    func importAudio(_ url: URL) {
        guard let store else { return }
        perform(.importing) { _ in
            let imported = try await self.storage.copy(url, into: store)
            self.useClip(imported)
        }
    }

    var hasSharedAudioWaiting: Bool {
        guard let inbox = try? SharedAudioInbox.open() else { return false }
        return (try? inbox.pending().isEmpty == false) ?? false
    }

    func importSharedAudioIfNeeded() {
        guard !busy, let store, let inbox = try? SharedAudioInbox.open(),
              let entries = try? inbox.pending().filter({ !seenShares.contains($0.id) }), !entries.isEmpty else { return }
        perform(.importing) { _ in
            for entry in entries {
                try Task.checkCancellation()
                do {
                    let imported = try await self.storage.copy(entry.audioURL, id: entry.id, into: store)
                    // A replay after a crash between database commit and inbox cleanup reuses the same clip ID.
                    try? inbox.remove(entry)
                    if self.clip == nil { self.useClip(imported) }
                } catch where Task.isCancelled { throw CancellationError() }
                catch { self.unreadableShares.append(entry) }
                self.seenShares.insert(entry.id)
            }
        }
    }

    func removeSharedCopy(_ entry: SharedAudioInbox.Entry) {
        do {
            try SharedAudioInbox.open().remove(entry)
            unreadableShares.removeAll { $0.id == entry.id }
        } catch { self.error = error.localizedDescription }
    }

    func suggestTitle(for jobID: UUID) async {
        guard phase == .idle, job?.id == jobID, job?.isComplete == true, job?.summary == nil,
              let transcript = RecordingTitles.sample(segments), requestedTitles.insert(jobID).inserted else { return }
        let title = await RecordingTitles.suggest(in: transcript)
        if Task.isCancelled { requestedTitles.remove(jobID); return }
        if let title { titleSuggestions[jobID] = title }
    }

    func dismissSuggestedTitle(for jobID: UUID) { titleSuggestions[jobID] = nil }

    func useSuggestedTitle(for jobID: UUID) throws {
        guard job?.id == jobID, let title = titleSuggestions[jobID] else { throw JobError.missing }
        let updated = try requireStore().acceptSuggestedTitle(jobID: jobID, title: title)
        clip = updated.clip
        job = updated.job
        dismissSuggestedTitle(for: jobID)
        refreshLibrary()
    }

    func generateSummary(for jobID: UUID, revision: Int) async throws {
        let log = SessionDiagnostics.shared
        log.record(.summaryRequested(segments: segments.count))
        var saving = false
        do {
            let notes = try await RecordingSummaries.generate(for: segments)
            try Task.checkCancellation()
            guard job?.id == jobID else { throw CancellationError() }
            saving = true
            job = try requireStore().saveSummary(jobID: jobID, revision: revision, notes: notes)
            log.record(.summarySaved(partial: notes.isPartial))
        } catch {
            if Task.isCancelled || error is CancellationError {
                log.record(.summaryCancelled)
            } else if case JobError.staleSummary = error {
                log.record(.summaryFailed(reason: .staleRevision))
            } else {
                log.record(.summaryFailed(reason: saving ? .save : RecordingSummaries.failureCategory(error)))
            }
            throw error
        }
    }

    func searchLibrary(_ query: String) async throws -> [LibraryHit] {
        guard let store else { return [] }
        return try await storage.search(query, in: store)
    }

    func openLibraryHit(_ hit: LibraryHit) {
        guard !busy, let store else { return }
        useClip(hit.clip)
        do {
            let matchingRun = try hit.jobID.map { try store.job($0) } ?? store.preferredLibraryRun(clipID: hit.clip.id)
            guard let matchingRun, matchingRun.clipID == hit.clip.id else { return }
            selectEngine(matchingRun.options.engine)
            selectRun(matchingRun)
        } catch { self.error = error.localizedDescription }
    }

    func startRecording(from recovery: RecordingDraft? = nil) {
        guard !busy, let store else { return }
        if let recovery {
            guard recovery.canResume, pendingRecordings.contains(where: { $0.id == recovery.id }) else { return }
        }
        microphonePermissionDenied = false
        discardCapture = false
        perform(.requestingMicrophone) { [weak self] _ in
            guard let self else { return }
            guard await AVAudioApplication.requestRecordPermission() else {
                self.microphonePermissionDenied = true
                throw MicrophoneCapture.CaptureError.permissionDenied
            }
            try Task.checkCancellation()
            let draft = try recovery ?? store.beginRecording()
            do {
                try self.microphone.start(in: draft.partsDirectory, resumeAt: draft.duration ?? 0, onInterruption: { [weak self] in
                    self?.didPauseRecording(.interruption)
                }, onSample: { [weak self] elapsed, peak in
                    self?.recordingActivity.sample(elapsed: elapsed, peak: peak)
                }) { [weak self] notice in
                    guard let self else { return }
                    RecordingActivityCommands.unregister(draft.id)
                    self.recordingActivity.end()
                    self.resumeCaptureOnForeground = false
                    self.recordingPause = nil
                    self.phase = .idle
                    if self.discardCapture { self.discardRecording(draft) }
                    else { self.saveRecording(draft, notice: notice) }
                }
            } catch {
                if recovery == nil { try? store.discardRecording(draft) }
                throw error
            }
            self.pendingRecordings.removeAll { $0.id == draft.id }
            self.phase = .recording
            RecordingActivityCommands.register(draft.id) { [weak self] command in
                await self?.runRecordingCommand(command)
            }
            self.recordingActivity.start(recordingID: draft.id, elapsed: self.microphone.elapsed)
            self.microphone.confirmStart()
        }
    }

    func recordingPeakPower() -> Float? { microphone.peakPower() }

    /// Comes from the recorder, so pauses are not counted.
    func recordingElapsed() -> Double { microphone.elapsed }

    func pauseRecording() { pauseRecording(whenPublished: nil) }

    private func pauseRecording(whenPublished completion: CheckedContinuation<Void, Never>?) {
        guard phase == .recording, !recordingPaused else { completion?.resume(); return }
        microphone.pause()
        didPauseRecording(.user, whenPublished: completion)
    }

    private func didPauseRecording(_ reason: RecordingPause, whenPublished completion: CheckedContinuation<Void, Never>? = nil) {
        guard phase == .recording else { completion?.resume(); return }
        recordingPause = reason
        recordingActivity.pause(elapsed: microphone.elapsed, whenPublished: completion)
    }

    private func runRecordingCommand(_ command: RecordingActivityCommands.Command) async {
        guard phase == .recording else { return }
        switch command {
        case .pause:
            // Return to the system only after publishing the frozen state (or a newer state replaces it).
            await withCheckedContinuation { pauseRecording(whenPublished: $0) }
        case .resume:
            // Foreground intents may be delivered during the scene transition. Don't reopen
            // the microphone until the user has unlocked and the recorder is visible again.
            if UIApplication.shared.applicationState == .active { resumeRecording() }
            else { resumeCaptureOnForeground = true }
        case .stop:
            stopRecording()
            // Keep the intent alive through the save while the app may be in the background.
            await operation?.value
        }
    }

    func resumeRequestedCaptureIfNeeded() {
        guard resumeCaptureOnForeground else { return }
        resumeCaptureOnForeground = false
        resumeRecording()
    }

    func resumeRecording() {
        guard phase == .recording, recordingPaused else { return }
        do {
            try microphone.resume()
            recordingPause = nil
            recordingActivity.resume(elapsed: microphone.elapsed)
            error = nil
        } catch { self.error = error.localizedDescription }
    }

    func stopRecording() { microphone.stop() }

    func discardActiveRecording() {
        guard phase == .recording else { return }
        discardCapture = true
        microphone.stop()
    }

    func saveRecording(_ draft: RecordingDraft, notice: String? = nil) {
        guard let store else { return }
        perform(.savingRecording) { _ in
            defer { self.pendingRecordings = (try? store.pendingRecordings()) ?? self.pendingRecordings }
            do {
                let saved = try await store.saveRecording(draft)
                self.useClip(saved)
                self.notice = notice
            } catch {
                self.notice = ui("The original recording was kept in the local recovery list.")
                throw error
            }
        }
    }

    func discardRecording(_ draft: RecordingDraft) {
        guard !busy, let store else { return }
        do {
            try store.discardRecording(draft)
            pendingRecordings = try store.pendingRecordings()
        } catch { self.error = error.localizedDescription }
    }

    func prepare() -> Bool {
        guard !busy, let models else { return false }
        let engine = engine
        preparationOutcome = nil
        perform(.downloading(0)) { [weak self] id in
            // The download SDK can report an offline-cache error instead of a URL error.
            let connection = NWPathMonitor()
            connection.start(queue: DispatchQueue.global(qos: .utility))
            defer { connection.cancel() }
            do {
                let setup = try await models.prepare(engine) { [weak self] value in
                    Task { @MainActor [weak self] in
                        guard let self, self.operationID == id, case let .downloading(current) = self.phase else { return }
                        self.phase = .downloading(max(current, value))
                    }
                } onFirstLoad: { [weak self] in
                    await self?.advance(to: .firstLoad)
                }
                self?.setup = setup
                self?.preparationOutcome = .ready
            } catch where Task.isCancelled {
                self?.preparationOutcome = .cancelled
            } catch {
                guard let self else { return }
                if case .downloading = self.phase,
                   connection.currentPath.status == .unsatisfied || Self.isOfflineError(error as NSError) {
                    self.preparationOutcome = .offline
                } else {
                    self.preparationOutcome = .failed(error.localizedDescription)
                }
            }
        }
        return true
    }

    private static func isOfflineError(_ error: NSError, depth: Int = 0) -> Bool {
        if error.domain == NSURLErrorDomain,
           [URLError.notConnectedToInternet.rawValue, URLError.networkConnectionLost.rawValue].contains(error.code) {
            return true
        }
        guard depth < 4, let underlying = error.userInfo[NSUnderlyingErrorKey] as? NSError else { return false }
        return isOfflineError(underlying, depth: depth + 1)
    }

    func removeModel(_ model: Engine) {
        guard !busy, let models else { return }
        do {
            try models.remove(model)
            if model == engine { setup = nil }
        } catch { self.error = error.localizedDescription }
    }

    func start(resume: Bool) {
        guard let clip, let models, let store, let setup else { return }
        let options = TranscriptionOptions(engine: engine, includeWords: includeWords)
        let existing = resume ? job : nil
        perform(.warmLoad) { _ in
            try Task.checkCancellation()
            let current = try existing ?? store.newJob(clip: clip, options: options, modelPreparation: setup.timing)
            guard !current.isComplete else { return }
            self.activeRunID = current.id
            self.selectRun(current)
            let platform = BenchmarkPlatform.current
            let loading = RunMeter()
            do { // Release the ASR models before loading the speaker pack.
                let decoder: any WindowDecoder
                let loadHealth: RunHealth
                do {
                    defer { loading.stop() }
                    decoder = try await models.load(current.options.engine)
                    loadHealth = loading.snapshot()
                }
                try Task.checkCancellation()
                let attempt = try store.beginAttempt(jobID: current.id, warmLoadSeconds: loadHealth.wallSeconds,
                                                     warmLoadPeakFootprintBytes: loadHealth.peakFootprintBytes, platform: platform)
                self.job = attempt
                self.phase = .transcribing
                let meter = RunMeter()
                defer { meter.stop() }
                let runner = TranscriptionRunner(store: store)
                do {
                    _ = try await runner.run(audioURL: store.audioURL(for: clip), jobID: current.id,
                                             decoder: decoder) { updated, newSegments in
                        await self.checkpoint(updated, newSegments, meter: meter, store: store)
                    }
                } catch {
                    self.job = try store.recordHealth(jobID: current.id, health: meter.snapshot())
                    throw error
                }
                self.job = try store.recordHealth(jobID: current.id, health: meter.snapshot(complete: true))
            }
            self.activeRunID = nil // Canceling speaker separation never interrupts a completed transcript.
            if !Task.isCancelled { try await self.labelVoices(clip: clip, jobID: current.id, store: store) }
        }
    }

    private func checkpoint(_ job: Job, _ newSegments: [TranscriptSegment], meter: RunMeter, store: JobStore) {
        self.job = job
        segments.append(contentsOf: newSegments)
        // Sample persisted here too so an OS kill retains telemetry through the last checkpoint.
        do { self.job = try store.recordHealth(jobID: job.id, health: meter.snapshot()) }
        catch { self.error = error.localizedDescription }
    }

    func stop(reason: RunStopReason = .user) {
        guard let operation, phase != .pausing, phase != .savingRecording, phase != .recording else { return }
        phase = .pausing
        operation.cancel()
        if let store, let id = activeRunID {
            do { job = try store.markInterrupted(jobID: id, reason: reason) }
            catch { self.error = error.localizedDescription }
        }
    }

    private func advance(to next: Phase) { if !Task.isCancelled { phase = next } }

    private func perform(_ nextPhase: Phase, _ work: @escaping @MainActor (UUID) async throws -> Void) {
        guard operation == nil, phase == .idle else { return }
        let id = UUID()
        phase = nextPhase
        operationID = id
        error = nil
        notice = nil
        operation = Task {
            defer {
                if self.phase != .recording { self.phase = .idle }
                self.operation = nil
                self.operationID = nil
                self.activeRunID = nil
            }
            do { try await work(id) }
            catch where Task.isCancelled { /* The previous completed checkpoint remains intact. */ }
            catch {
                self.error = error.localizedDescription
                if let store = self.store, let id = self.activeRunID {
                    if let paused = try? store.markInterrupted(jobID: id, reason: .failed) { self.job = paused }
                }
            }
            self.refreshLibrary()
            do { if let clip { runs = try store?.jobs(clipID: clip.id).filter { $0.options.engine == engine } ?? [] } }
            catch { self.error = error.localizedDescription }
        }
    }

    func exportBenchmark() throws -> Data {
        guard let clip, let job else { throw JobError.missing }
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys, .withoutEscapingSlashes]
        encoder.dateEncodingStrategy = .iso8601
        return try encoder.encode(BenchmarkReport(clip: clip, job: job))
    }

    /// The speaker shown on a line of the open run, if voices were separated.
    func speakerName(for segment: TranscriptSegment) -> String? {
        guard let speakers, let voice = speakers.assignments[segment.id] else { return nil }
        return speakers.displayName(voice)
    }

    /// Bookmarks and notes as Markdown, made on the device. Lines come from the open run, with its corrections.
    func exportMoments() throws -> Data {
        guard let clip else { throw JobError.missing }
        let entries = moments.map { moment in
            let line = MomentLines.segment(for: moment.at, in: segments)
            return MomentExportEntry(at: line?.start ?? moment.at, speaker: line.flatMap(speakerName(for:)),
                                     title: moment.bookmarked ? moment.name ?? ui("Bookmark") : ui("Note"),
                                     quote: line?.text, note: moment.note)
        }
        return MomentExport.markdown(title: clip.displayTitle, entries: entries)
    }

    func exportTranscript(as format: TranscriptFormat = .json, includeTimes: Bool = true) throws -> Data {
        guard let job, let store else { throw JobError.missing }
        return try store.exportTranscript(jobID: job.id, as: format, includeTimes: includeTimes, speakerName: voiceName)
    }
}

private actor LocalStorageWorker {
    func copy(_ url: URL, id: UUID = UUID(), into store: JobStore) throws -> Clip {
        let accessing = url.startAccessingSecurityScopedResource()
        defer { if accessing { url.stopAccessingSecurityScopedResource() } }
        return try store.importClip(from: url, id: id)
    }

    func search(_ query: String, in store: JobStore) throws -> [LibraryHit] {
        try Task.checkCancellation()
        return try store.searchLibrary(query)
    }
}
