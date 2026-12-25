#if DIARIZATION_VALIDATION
import AmicoCore
import Foundation

/// Internal, opt-in measurement on public or consented inputs. Uses the real library, model
/// installer, ASR job and speaker pass; only writes into this app's local Documents folder.
@MainActor enum SpeakerValidation {
    private struct Report: Encodable {
        struct Turn: Encodable { let start: Double; let end: Double; let speaker: String }
        let audioSeconds: Double
        let diarizeWallSeconds: Double
        let peakFootprintBytes: UInt64?
        let platform: BenchmarkPlatform
        let speakers: [String]
        let turns: [Turn]
        let segments: [TranscriptSegment]
    }

    static func runIfRequested(_ model: Workstation) async {
        let env = ProcessInfo.processInfo.environment
        guard let inputs = env["AMICO_SPEAKER_VALIDATION_INPUTS"], !inputs.isEmpty else { return }
        let folder = URL.documentsDirectory.appending(path: "SpeakerValidation", directoryHint: .isDirectory)
        do {
            if !model.speakerReady, env["AMICO_SPEAKER_VALIDATION_DOWNLOAD"] == "1" {
                model.prepareSpeakers()
                try await wait(model)
            }
            guard model.speakerReady else { throw Failure("Speaker model is not ready") }
            model.selectEngine(Engine(rawValue: env["AMICO_SPEAKER_VALIDATION_ASR"] ?? "parakeet") ?? .parakeet)
            guard model.setup != nil else { throw Failure("Prepare ASR model first") }
            for input in inputs.split(separator: ",").map(String.init) {
                guard !input.contains("/"), !input.contains("..") else { throw Failure("Use file names in Documents/SpeakerValidation") }
                let audio = folder.appending(path: input)
                model.importAudio(audio)
                try await wait(model)
                guard let clip = model.clip else { throw Failure("Audio did not import") }
                try model.savePeople(["Guest"], for: clip.id)
                model.start(resume: false)
                try await wait(model)
                guard model.job?.isComplete == true, let labels = model.speakers, let measured = model.speakerMeasurement else {
                    throw Failure("No completed speaker pass")
                }
                let report = Report(audioSeconds: clip.duration, diarizeWallSeconds: measured.wallSeconds,
                    peakFootprintBytes: measured.peakFootprintBytes, platform: .current, speakers: labels.voices,
                    turns: labels.turns.map { Report.Turn(start: $0.start, end: $0.end, speaker: $0.voice) },
                    segments: model.segments.map {
                        var line = $0; line.speaker = labels.assignments[line.id]; return line
                    })
                let output = folder.appending(path: audio.deletingPathExtension().lastPathComponent + ".app.diarization.json")
                try JSONEncoder().encode(report).write(to: output, options: .atomic)
            }
            try "done".write(to: folder.appending(path: "status.txt"), atomically: true, encoding: .utf8)
        } catch {
            try? error.localizedDescription.write(to: folder.appending(path: "status.txt"), atomically: true, encoding: .utf8)
        }
    }

    private static func wait(_ model: Workstation) async throws {
        while model.busy { try await Task.sleep(for: .milliseconds(150)) }
        if let message = model.error { throw Failure(message) }
    }

    private struct Failure: LocalizedError {
        let errorDescription: String?
        init(_ text: String) { errorDescription = text }
    }
}
#endif
