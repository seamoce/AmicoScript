#if DEBUG || DIARIZATION_SPIKE
// Measurement spike only: no UI, not compiled into normal Release builds.
// Runs FluidAudio's offline diarizer (pyannote Community-1 segmentation + WeSpeaker ResNet34 embeddings + PLDA/VBx)
// on a 16 kHz mono file and gives each transcript segment the speaker that overlaps it most.
// On the phone it starts from the launch environment; see BENCHMARKS.md "Speaker diarization spike".
// The Mac command-line runner in Tools/DiarizationSpike compiles this same file.
import CoreML
import CryptoKit
import FluidAudio
import Foundation

enum DiarizationSpike {
    static let fluidAudioVersion = "FluidAudio 0.18.7"
    static let modelRepository = "FluidInference/speaker-diarization-coreml"

    struct Turn: Codable, Equatable, Sendable {
        let start: Double
        let end: Double
        let speaker: String
    }

    struct TranscriptFile: Decodable {
        struct Segment: Decodable { let start: Double; let end: Double; let text: String? }
        let segments: [Segment]
    }

    struct LabeledSegment: Codable, Equatable, Sendable {
        let start: Double
        let end: Double
        let text: String?
        /// Speaker with the largest overlap in time; nil when no turn overlaps.
        let speaker: String?
        /// Share of the segment covered by that speaker (0...1).
        let coverage: Double
    }

    struct Report: Codable, Sendable {
        let input: String
        let inputSHA256: String
        let audioSeconds: Double
        let hardware: String
        let os: String
        let simulator: Bool
        let package: String
        let repository: String
        let revision: String
        let modelFiles: [String]
        let modelBytes: Int64
        let computeUnits: String
        /// Speaker count given to clustering; nil lets VBx decide.
        let speakerHint: Int?
        /// First load in this process: download if missing plus Core ML compile/specialization.
        let coldPrepareSeconds: Double
        /// Fresh manager loading the same files from disk.
        let warmLoadSeconds: Double
        /// Audio read + segmentation + embeddings + clustering, after warm load.
        let diarizeWallSeconds: Double
        let realTimeFactor: Double
        let baselineFootprintBytes: UInt64
        let peakFootprintBytes: UInt64
        let thermalStart: String
        let thermalEnd: String
        let speakers: [String]
        let turns: [Turn]
        let segments: [LabeledSegment]?
        let segmentationSeconds: Double?
        let embeddingSeconds: Double?
        let clusteringSeconds: Double?
    }

    /// Speaker that overlaps each span most in time. Ties go to the speaker seen first in `turns`.
    static func assign(_ spans: [(start: Double, end: Double)], turns: [Turn]) -> [(speaker: String?, coverage: Double)] {
        let sorted = turns.sorted { $0.start < $1.start }
        var order: [String: Int] = [:]
        for turn in sorted where order[turn.speaker] == nil { order[turn.speaker] = order.count }
        var first = 0
        return spans.map { span in
            while first < sorted.count && sorted[first].end <= span.start - 30 { first += 1 } // turns rarely exceed 30 s
            var overlap: [String: Double] = [:]
            var index = first
            while index < sorted.count && sorted[index].start < span.end {
                let turn = sorted[index]
                let shared = min(span.end, turn.end) - max(span.start, turn.start)
                if shared > 0 { overlap[turn.speaker, default: 0] += shared }
                index += 1
            }
            guard let best = overlap.max(by: { a, b in
                a.value != b.value ? a.value < b.value : order[a.key, default: .max] > order[b.key, default: .max]
            }) else { return (nil, 0) }
            let length = span.end - span.start
            return (best.key, length > 0 ? min(1, best.value / length) : 0)
        }
    }

    static func run(audio: URL, transcript: URL?, output: URL, models: URL,
                    computeUnits: MLComputeUnits = .all, speakers: Int? = nil,
                    hardware: String, simulator: Bool) async throws -> Report {
        let sampler = FootprintSampler()
        let baseline = sampler.current()
        let thermalStart = thermalLabel(ProcessInfo.processInfo.thermalState)
        let clock = ContinuousClock()
        let configuration = MLModelConfiguration()
        configuration.computeUnits = computeUnits

        sampler.start()
        var start = clock.now
        let cold = OfflineDiarizerManager()
        try await cold.prepareModels(directory: models, configuration: configuration)
        let coldSeconds = start.duration(to: .now).seconds

        start = clock.now
        var config = OfflineDiarizerConfig.default
        config.clustering.numSpeakers = speakers
        let manager = OfflineDiarizerManager(config: config)
        try await manager.prepareModels(directory: models, configuration: configuration)
        let warmSeconds = start.duration(to: .now).seconds

        start = clock.now
        let result = try await manager.process(audio)
        let diarizeSeconds = start.duration(to: .now).seconds
        let peak = sampler.stop()

        let turns = result.segments
            .map { Turn(start: Double($0.startTimeSeconds), end: Double($0.endTimeSeconds), speaker: $0.speakerId) }
            .sorted { $0.start < $1.start }
        var labeled: [LabeledSegment]?
        if let transcript {
            let file = try JSONDecoder().decode(TranscriptFile.self, from: Data(contentsOf: transcript))
            let picks = assign(file.segments.map { ($0.start, $0.end) }, turns: turns)
            labeled = zip(file.segments, picks).map {
                LabeledSegment(start: $0.start, end: $0.end, text: $0.text, speaker: $1.speaker, coverage: $1.coverage)
            }
        }
        let duration = try audioSeconds(audio)
        let files = modelFiles(models)
        let report = Report(
            input: audio.lastPathComponent, inputSHA256: try sha256(audio), audioSeconds: duration,
            hardware: hardware, os: ProcessInfo.processInfo.operatingSystemVersionString, simulator: simulator,
            package: fluidAudioVersion, repository: modelRepository, revision: Repo.diarizer.revision,
            modelFiles: files.names, modelBytes: files.bytes, computeUnits: label(computeUnits), speakerHint: speakers,
            coldPrepareSeconds: coldSeconds, warmLoadSeconds: warmSeconds, diarizeWallSeconds: diarizeSeconds,
            realTimeFactor: diarizeSeconds / duration, baselineFootprintBytes: baseline, peakFootprintBytes: peak,
            thermalStart: thermalStart, thermalEnd: thermalLabel(ProcessInfo.processInfo.thermalState),
            speakers: Array(Set(turns.map(\.speaker))).sorted(), turns: turns, segments: labeled,
            segmentationSeconds: result.timings.map { $0.segmentationSeconds },
            embeddingSeconds: result.timings.map { $0.embeddingExtractionSeconds },
            clusteringSeconds: result.timings.map { $0.speakerClusteringSeconds })
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        try encoder.encode(report).write(to: output, options: .atomic)
        return report
    }

    private static func audioSeconds(_ url: URL) throws -> Double {
        let size = try FileManager.default.attributesOfItem(atPath: url.path)[.size] as? Int ?? 0
        return Double(max(0, size - 44)) / 32_000 // 16 kHz mono PCM16 WAV
    }

    private static func sha256(_ url: URL) throws -> String {
        let handle = try FileHandle(forReadingFrom: url)
        defer { try? handle.close() }
        var hash = SHA256()
        while let chunk = try handle.read(upToCount: 1 << 20), !chunk.isEmpty { hash.update(data: chunk) }
        return hash.finalize().map { String(format: "%02x", $0) }.joined()
    }

    private static func modelFiles(_ root: URL) -> (names: [String], bytes: Int64) {
        guard let walker = FileManager.default.enumerator(at: root, includingPropertiesForKeys: [.fileSizeKey, .isRegularFileKey])
        else { return ([], 0) }
        var names = Set<String>()
        var bytes: Int64 = 0
        for case let url as URL in walker {
            guard let values = try? url.resourceValues(forKeys: [.fileSizeKey, .isRegularFileKey]), values.isRegularFile == true
            else { continue }
            bytes += Int64(values.fileSize ?? 0)
            let relative = url.path.replacingOccurrences(of: root.path + "/", with: "")
            if let name = relative.split(separator: "/").first(where: { $0.hasSuffix(".mlmodelc") || $0.hasSuffix(".json") }) {
                names.insert(String(name))
            }
        }
        return (names.sorted(), bytes)
    }

    private static func label(_ units: MLComputeUnits) -> String {
        switch units {
        case .cpuOnly: "cpuOnly"
        case .cpuAndGPU: "cpuAndGPU"
        case .cpuAndNeuralEngine: "cpuAndNeuralEngine"
        case .all: "all"
        @unknown default: "unknown"
        }
    }

    private static func thermalLabel(_ state: ProcessInfo.ThermalState) -> String {
        switch state {
        case .nominal: "nominal"
        case .fair: "fair"
        case .serious: "serious"
        case .critical: "critical"
        @unknown default: "unknown"
        }
    }
}

/// Samples process physical footprint every 100 ms off the main thread.
final class FootprintSampler: @unchecked Sendable {
    private let lock = NSLock()
    private var peak: UInt64 = 0
    private var timer: DispatchSourceTimer?

    func current() -> UInt64 {
        var info = task_vm_info_data_t()
        var count = mach_msg_type_number_t(MemoryLayout<task_vm_info_data_t>.size / MemoryLayout<integer_t>.size)
        let result = withUnsafeMutablePointer(to: &info) {
            $0.withMemoryRebound(to: integer_t.self, capacity: Int(count)) {
                task_info(mach_task_self_, task_flavor_t(TASK_VM_INFO), $0, &count)
            }
        }
        return result == KERN_SUCCESS ? info.phys_footprint : 0
    }

    func start() {
        let timer = DispatchSource.makeTimerSource(queue: .global(qos: .utility))
        timer.schedule(deadline: .now(), repeating: .milliseconds(100))
        timer.setEventHandler { [weak self] in self?.sample() }
        self.timer = timer
        timer.resume()
    }

    func stop() -> UInt64 {
        sample()
        timer?.cancel()
        timer = nil
        lock.lock(); defer { lock.unlock() }
        return peak
    }

    private func sample() {
        let value = current()
        lock.lock(); peak = max(peak, value); lock.unlock()
    }
}

extension Duration {
    fileprivate var seconds: Double { Double(components.seconds) + Double(components.attoseconds) / 1e18 }
}

#if os(iOS)
import UIKit

extension DiarizationSpike {
    /// Launch with AMICO_DIARIZATION_SPIKE="a.wav,b.wav" after copying the files (and optional
    /// a.transcript.json) to Documents/DiarizationSpike. Writes a.diarization.json next to them.
    /// AMICO_DIARIZATION_SPEAKERS=2 fixes the speaker count; AMICO_DIARIZATION_CPU=1 keeps Core ML on the CPU.
    /// Nothing leaves the phone: the only network use is the pinned model download.
    @MainActor static func startIfRequested() {
        guard let list = ProcessInfo.processInfo.environment["AMICO_DIARIZATION_SPIKE"], !list.isEmpty else { return }
        let folder = URL.documentsDirectory.appending(path: "DiarizationSpike", directoryHint: .isDirectory)
        let models = URL.applicationSupportDirectory.appending(path: "DiarizationSpikeModels", directoryHint: .isDirectory)
        let environment = ProcessInfo.processInfo.environment
        let units: MLComputeUnits = environment["AMICO_DIARIZATION_CPU"] == "1" ? .cpuOnly : .all
        let speakers = environment["AMICO_DIARIZATION_SPEAKERS"].flatMap { Int($0) }
        #if targetEnvironment(simulator)
        let hardware = ProcessInfo.processInfo.environment["SIMULATOR_MODEL_IDENTIFIER"] ?? "simulator"
        let simulator = true
        #else
        var system = utsname()
        uname(&system)
        let hardware = withUnsafeBytes(of: &system.machine) { String(decoding: $0.prefix { $0 != 0 }, as: UTF8.self) }
        let simulator = false
        #endif
        UIApplication.shared.isIdleTimerDisabled = true
        Task.detached(priority: .userInitiated) {
            for name in list.split(separator: ",").map(String.init) {
                let audio = folder.appending(path: name)
                let stem = audio.deletingPathExtension().lastPathComponent
                let transcript = folder.appending(path: "\(stem).transcript.json")
                let output = folder.appending(path: "\(stem).diarization.json")
                do {
                    let report = try await run(
                        audio: audio, transcript: FileManager.default.fileExists(atPath: transcript.path) ? transcript : nil,
                        output: output, models: models, computeUnits: units, speakers: speakers,
                        hardware: hardware, simulator: simulator)
                    print("DiarizationSpike \(name): \(report.speakers.count) speakers, \(report.diarizeWallSeconds) s")
                } catch {
                    try? "\(error)".write(to: folder.appending(path: "\(stem).diarization-error.txt"), atomically: true, encoding: .utf8)
                    print("DiarizationSpike \(name) failed: \(error)")
                }
            }
            try? "done".write(to: folder.appending(path: "done.txt"), atomically: true, encoding: .utf8)
            await MainActor.run { UIApplication.shared.isIdleTimerDisabled = false }
        }
    }
}
#endif
#endif
