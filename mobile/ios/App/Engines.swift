import AmicoCore
import ArgmaxCore
import CoreML
import FluidAudio
import Foundation
@preconcurrency import WhisperKit

struct EngineSpec: Codable, Equatable, Sendable {
    let packageVersion: String
    let repository: String
    let revision: String
    let variant: String
    let decoding: String
    let compute: String
    let tokenizerRevision: String?

    static let whisperTokenizerRevision = "973afd24965f72e36ca33b3055d56a652f456b4d"

    static func forEngine(_ engine: Engine) -> Self {
        switch engine {
        case .whisper:
            .init(packageVersion: "WhisperKit 1.1.1", repository: "argmaxinc/whisperkit-coreml",
                  revision: "0f63a7800b00dd0226abd051b906c246e1907482", variant: "openai_whisper-small",
                  decoding: "Transcribe; language auto per window; temperature 0 with default fallbacks; topK 5; no VAD chunking; word alignment on",
                  compute: ModelComputeOptions().audioEncoderCompute == .cpuOnly ? "CPU (Simulator)" : "CPU/GPU mel; CPU/ANE encoder and decoder",
                  tokenizerRevision: whisperTokenizerRevision)
        case .parakeet:
            .init(packageVersion: "FluidAudio 0.18.7", repository: "FluidInference/parakeet-tdt-0.6b-v3-coreml",
                  revision: "7dd20fe6b1797d35f5e3307e8b1732d9a178edfe", variant: "Parakeet TDT 0.6B v3 (INT8 encoder)",
                  decoding: "Offline TDT; automatic language, no hint; default native windowing; token timings grouped into words",
                  compute: ModelFiles.parakeetCompute == .cpuOnly ? "CPU (Simulator)" : "CPU preprocessor; CPU/ANE encoder and decoder",
                  tokenizerRevision: nil)
        }
    }
}

struct ModelSetup: Codable, Sendable {
    let spec: EngineSpec
    let timing: PreparationTiming
}

struct ModelFiles: Sendable {
    let root: URL

    static var parakeetCompute: MLComputeUnits {
        #if targetEnvironment(simulator)
        .cpuOnly
        #else
        .cpuAndNeuralEngine
        #endif
    }

    func setup(_ engine: Engine) -> ModelSetup? {
        guard let data = try? Data(contentsOf: receipt(engine)),
              let setup = try? JSONDecoder().decode(ModelSetup.self, from: data),
              setup.spec == .forEngine(engine) else { return nil }
        return setup
    }

    /// Only this explicit setup path downloads anything. Reuses valid partial downloads.
    func prepare(
        _ engine: Engine,
        onDownload: @escaping @Sendable (Double) -> Void,
        onFirstLoad: @Sendable () async -> Void
    ) async throws -> ModelSetup {
        let spec = EngineSpec.forEngine(engine)
        let cache = folder(engine)
        try FileManager.default.createDirectory(at: cache, withIntermediateDirectories: true)
        let clock = ContinuousClock()
        let downloadStart = clock.now
        switch engine {
        case .whisper:
            let hub = HubApiWrapper(downloadBase: cache)
            _ = try await hub.snapshot(from: .init(id: spec.repository), revision: spec.revision,
                                       matching: ["\(spec.variant)/*"]) { onDownload($0.fractionCompleted * 0.99) }
            _ = try await hub.snapshot(from: .init(id: "openai/whisper-small"), revision: EngineSpec.whisperTokenizerRevision,
                                       matching: ["tokenizer.json", "tokenizer_config.json", "config.json"])
        case .parakeet:
            ModelRegistry.revisionOverrides = [spec.repository: spec.revision]
            // AsrModels.download combines network and Core ML warmup; ModelHub.download does not.
            try await ModelHub.download(.parakeetV3, to: cache, variant: "int8") {
                onDownload(min(1, $0.fractionCompleted * 2))
            }
        }
        try Task.checkCancellation()
        let downloadSeconds = downloadStart.duration(to: clock.now).secondsValue
        await onFirstLoad()
        let loadStart = clock.now
        let firstLoadSeconds: Double
        switch engine {
        case .whisper:
            let pipe = try await newWhisper()
            try await pipe.prewarmModels()
            firstLoadSeconds = loadStart.duration(to: clock.now).secondsValue
            // Validate the full local load before marking assets ready. A fresh
            // instance is loaded and measured separately at benchmark start.
            try Task.checkCancellation()
            try await pipe.loadModels()
        case .parakeet:
            _ = try localParakeet()
            firstLoadSeconds = loadStart.duration(to: clock.now).secondsValue
        }
        try Task.checkCancellation()
        let setup = ModelSetup(spec: spec, timing: PreparationTiming(downloadSeconds: downloadSeconds,
                               firstLoadSeconds: firstLoadSeconds, preparedAt: Date()))
        try JSONEncoder().encode(setup).write(to: receipt(engine), options: .atomic)
        return setup
    }

    func load(_ engine: Engine) async throws -> any WindowDecoder {
        guard setup(engine) != nil else { throw EngineError.needsSetup }
        switch engine {
        case .whisper:
            let pipe = try await newWhisper()
            try await pipe.loadModels()
            return LoadedWhisper(pipe: pipe)
        case .parakeet:
            let models = try localParakeet()
            let manager = AsrManager()
            try await manager.loadModels(models)
            return LoadedParakeet(manager: manager)
        }
    }

    func remove(_ engine: Engine) throws { try FileManager.default.removeItem(at: folder(engine)) }

    private func folder(_ engine: Engine) -> URL { root.appending(path: engine.rawValue, directoryHint: .isDirectory) }
    private func receipt(_ engine: Engine) -> URL { folder(engine).appending(path: "setup.json") }

    private func newWhisper() async throws -> WhisperKit {
        let spec = EngineSpec.forEngine(.whisper)
        let hub = HubApiWrapper(downloadBase: folder(.whisper))
        let model = hub.localRepoLocation(.init(id: spec.repository)).appending(path: spec.variant)
        let tokenizer = hub.localRepoLocation(.init(id: "openai/whisper-small"))
        // Validate locally before WhisperKit's fallback-to-Hub tokenizer path can run.
        _ = try await AutoTokenizerWrapper.from(modelFolder: tokenizer)
        return try await WhisperKit(WhisperKitConfig(modelFolder: model.path, tokenizerFolder: tokenizer,
                                                     verbose: false, prewarm: false, load: false, download: false))
    }

    private func localParakeet() throws -> AsrModels {
        let directory = folder(.parakeet).appending(path: Repo.parakeetV3.folderName)
        let config = MLModelConfiguration()
        config.computeUnits = Self.parakeetCompute
        return try AsrModels.loadLocal(from: directory, version: .v3, configuration: config, encoderPrecision: .int8)
    }

    enum EngineError: LocalizedError {
        case needsSetup, missingTimings
        var errorDescription: String? {
            switch self {
            case .needsSetup: "Prepare the selected model before starting an offline run."
            case .missingTimings: "The decoder returned speech without timestamps. This window was not saved; try resuming."
            }
        }
    }
}

/// The runner owns one decoder per attempt and calls it serially. No UI, download
/// callback or second job can access the SDK instance.
private struct LoadedWhisper: WindowDecoder, @unchecked Sendable {
    let pipe: WhisperKit

    func decode(_ samples: [Float], options: TranscriptionOptions) async throws -> DecodedWindow {
        let results = try await pipe.transcribe(audioArray: samples, decodeOptions: DecodingOptions(
            detectLanguage: true, skipSpecialTokens: true, wordTimestamps: true, concurrentWorkerCount: 1
        ))
        try Task.checkCancellation()
        let segments = results.flatMap(\.segments).compactMap { segment -> TranscriptSegment? in
            guard !segment.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return nil }
            return TranscriptSegment(start: Double(segment.start), end: Double(segment.end), text: segment.text,
                                     words: segment.words?.map {
                TranscriptWord(word: $0.word, start: Double($0.start), end: Double($0.end), probability: Double($0.probability))
            })
        }
        return DecodedWindow(segments: segments, language: segments.isEmpty ? nil : results.first?.language)
    }
}

private struct LoadedParakeet: WindowDecoder {
    let manager: AsrManager

    func decode(_ samples: [Float], options: TranscriptionOptions) async throws -> DecodedWindow {
        let layers = await manager.decoderLayerCount
        var state = TdtDecoderState.make(decoderLayers: layers)
        var audio = samples
        let minimum = ASRConstants.minimumRequiredSamples(forSampleRate: Int(LocalAudio.sampleRate))
        if audio.count < minimum { audio.append(contentsOf: repeatElement(0, count: minimum - audio.count)) }
        let result = try await manager.transcribe(audio, decoderState: &state)
        try Task.checkCancellation()
        let words = buildWordTimings(from: result.tokenTimings ?? [])
        if words.isEmpty && !result.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            throw ModelFiles.EngineError.missingTimings
        }
        var segments: [TranscriptSegment] = []
        var group: [TranscriptWord] = []
        func flush() {
            guard let start = group.first?.start, let end = group.last?.end else { return }
            segments.append(TranscriptSegment(start: start, end: end, text: group.map(\.word).joined(separator: " "), words: group))
            group.removeAll(keepingCapacity: true)
        }
        for word in words {
            group.append(TranscriptWord(word: word.word, start: word.startTime, end: word.endTime))
            if word.word.last.map({ ".!?".contains($0) }) == true || word.endTime - (group.first?.start ?? 0) >= 7 { flush() }
        }
        flush()
        return DecodedWindow(segments: segments)
    }
}
