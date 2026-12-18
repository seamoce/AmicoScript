import AmicoCore
import CoreML
import CryptoKit
import FluidAudio
import Foundation

/// Deliberately never calls FluidAudio's auto-downloading loader. Even a damaged receipt or a
/// missing file cannot cause network access when transcribing a private recording.
struct SpeakerModel: Sendable {
    static let revision = "df2625ac79a7ac6b65ad868fee6d80f320da4232"
    static let source = URL(string: "https://huggingface.co/FluidInference/speaker-diarization-coreml")!
    static let bytes = 21_786_966
    let root: URL

    private struct Artifact: Decodable {
        let path: String
        let bytes: Int
        let sha256: String
    }

    private struct Receipt: Codable {
        let revision: String
        let installedAt: Date
    }

    private struct Parameters: Decodable {
        struct Tensor: Decodable { let data_base64: String }
        let tensors: [String: Tensor]
    }

    private static let manifest: [Artifact] = (try? Bundle.main.url(forResource: "SpeakerModelManifest", withExtension: "json")
        .map { try JSONDecoder().decode([Artifact].self, from: Data(contentsOf: $0)) }) ?? []

    private var directory: URL { root.appending(path: "Speakers-\(Self.revision)") }

    var ready: Bool {
        guard !Self.manifest.isEmpty,
              let data = try? Data(contentsOf: directory.appending(path: "receipt.json")),
              let receipt = try? JSONDecoder().decode(Receipt.self, from: data), receipt.revision == Self.revision else { return false }
        return Self.manifest.allSatisfy {
            (try? directory.appending(path: $0.path).resourceValues(forKeys: [.fileSizeKey]).fileSize) == $0.bytes
        }
    }

    func remove() throws {
        if FileManager.default.fileExists(atPath: directory.path) { try FileManager.default.removeItem(at: directory) }
    }

    @concurrent func install(progress: @escaping @Sendable (Double) -> Void, probing: @escaping @Sendable () -> Void) async throws {
        if ready { return }
        guard Self.manifest.map(\.bytes).reduce(0, +) == Self.bytes else { throw CocoaError(.fileReadCorruptFile) }
        let stage = root.appending(path: ".speaker-staging")
        let fs = FileManager.default
        try? fs.removeItem(at: stage)
        try fs.createDirectory(at: stage, withIntermediateDirectories: true)
        defer { try? fs.removeItem(at: stage) }
        let session = URLSession(configuration: .ephemeral)
        defer { session.invalidateAndCancel() }
        var bytes = 0
        for artifact in Self.manifest {
            try Task.checkCancellation()
            let url = Self.source.appending(path: "resolve/\(Self.revision)/\(artifact.path)")
            let listener = DownloadProgress(before: bytes, limit: artifact.bytes, report: progress)
            let (temporary, response) = try await session.download(for: URLRequest(url: url), delegate: listener)
            defer { try? fs.removeItem(at: temporary) }
            guard (response as? HTTPURLResponse)?.statusCode == 200,
                  try temporary.resourceValues(forKeys: [.fileSizeKey]).fileSize == artifact.bytes else { throw URLError(.badServerResponse) }
            let data = try Data(contentsOf: temporary, options: .mappedIfSafe)
            guard SHA256.hash(data: data).map({ String(format: "%02x", $0) }).joined() == artifact.sha256 else {
                throw CocoaError(.fileReadCorruptFile)
            }
            let target = stage.appending(path: artifact.path)
            try fs.createDirectory(at: target.deletingLastPathComponent(), withIntermediateDirectories: true)
            try fs.moveItem(at: temporary, to: target)
            bytes += artifact.bytes
            progress(Double(bytes) / Double(Self.bytes))
        }
        try Task.checkCancellation()
        probing()
        let manager = try await Self.load(stage, count: nil)
        _ = try await manager.prepare(audio: [Float](repeating: 0, count: 160_000))
        try Task.checkCancellation()
        try JSONEncoder().encode(Receipt(revision: Self.revision, installedAt: .now))
            .write(to: stage.appending(path: "receipt.json"), options: .atomic)
        try remove()
        try fs.moveItem(at: stage, to: directory)
    }

    @concurrent func process(_ audio: URL, count: Int?) async throws -> [VoiceTurn] {
        guard ready else { return [] }
        let manager = try await Self.load(directory, count: count)
        try Task.checkCancellation()
        let source = try await PlaybackSource.prepare(audio)
        let result = try await manager.process(source.url)
        withExtendedLifetime(source) {}
        try Task.checkCancellation()
        return result.segments.map { VoiceTurn(start: Double($0.startTimeSeconds), end: Double($0.endTimeSeconds), voice: $0.speakerId) }
    }

    private static func load(_ folder: URL, count: Int?) async throws -> OfflineDiarizerManager {
        func model(_ name: String, units: MLComputeUnits = .all) async throws -> MLModel {
            let config = MLModelConfiguration()
            config.computeUnits = units
            return try await MLModel.load(contentsOf: folder.appending(path: "\(name).mlmodelc"), configuration: config)
        }
        let parameters = try JSONDecoder().decode(Parameters.self, from: Data(contentsOf: folder.appending(path: "plda-parameters.json")))
        guard let encoded = parameters.tensors["psi"]?.data_base64, let data = Data(base64Encoded: encoded),
              !data.isEmpty, data.count.isMultiple(of: 4) else { throw CocoaError(.fileReadCorruptFile) }
        let psi = data.withUnsafeBytes { bytes in
            stride(from: 0, to: bytes.count, by: 4).map {
                Double(Float(bitPattern: UInt32(littleEndian: bytes.loadUnaligned(fromByteOffset: $0, as: UInt32.self))))
            }
        }
        let models = try await OfflineDiarizerModels(segmentationModel: model("Segmentation"),
            fbankModel: model("FBank", units: .cpuOnly), embeddingModel: model("Embedding"),
            pldaRhoModel: model("PldaRho"), pldaPsi: psi, compilationDuration: 0)
        var config = OfflineDiarizerConfig.default
        config.clustering.numSpeakers = count
        let manager = OfflineDiarizerManager(config: config)
        manager.initialize(models: models)
        return manager
    }

    private final class DownloadProgress: NSObject, URLSessionDownloadDelegate, Sendable {
        let before: Int
        let limit: Int
        let report: @Sendable (Double) -> Void

        init(before: Int, limit: Int, report: @escaping @Sendable (Double) -> Void) {
            self.before = before; self.limit = limit; self.report = report
        }

        func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didFinishDownloadingTo location: URL) {}

        func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didWriteData bytesWritten: Int64,
                        totalBytesWritten: Int64, totalBytesExpectedToWrite: Int64) {
            if totalBytesWritten > limit { downloadTask.cancel(); return }
            report(Double(before + Int(totalBytesWritten)) / Double(SpeakerModel.bytes))
        }
    }
}
