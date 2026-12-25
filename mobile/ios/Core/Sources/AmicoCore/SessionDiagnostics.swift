import Foundation

/// In-memory only. Keep the event vocabulary closed: no paths, identifiers, text or error descriptions.
@MainActor
public final class SessionDiagnostics {
    public static let shared = SessionDiagnostics()
    static let capacity = 128

    public enum AudioFormat: String, Encodable, Sendable {
        case ogg, oga, opus, m4a, mp3, aac, wav, caf, flac, other
    }

    public enum SummaryFailure: String, Encodable, Sendable {
        case unavailable, noText, invalidResponse, contextLimit, modelAssets, unsupportedGuide
        case unsupportedLanguage, decoding, rateLimited, concurrentRequests, generation, staleRevision, save
        case timeout, unsupportedCapability, unsupportedContent, refusal, guardrail, schema, sessionMutation
    }

    public enum Event: Encodable, Sendable {
        case active, inactive, background
        case selectionChanged
        case playRequested(format: AudioFormat, target: Double, resume: Bool, reusedPlayer: Bool)
        case playStarted(duration: Double, applied: Double, playerTime: Double)
        case playFailed
        case seek(target: Double, applied: Double)
        case playbackSample(playerTime: Double, playing: Bool)
        case paused(position: Double)
        case summaryRequested(segments: Int)
        case summaryPass(selection: Bool, results: Int, skipped: Bool)
        case summaryModelError(selection: Bool, reason: SummaryFailure, code: Int, underlyingCode: Int?)
        case summaryFailed(reason: SummaryFailure)
        case summaryCancelled
        case summarySaved(partial: Bool)
    }

    private struct Entry: Encodable {
        let elapsedSeconds: Double
        let event: Event
    }

    private struct Report: Encodable {
        let schemaVersion = 1
        let appVersion = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String
        let build = Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String
        let osVersion = ProcessInfo.processInfo.operatingSystemVersionString
        let events: [Entry]
    }

    private let start = ProcessInfo.processInfo.systemUptime
    private var entries: [Entry] = []

    public func record(_ event: Event) {
        // A continuous waveform drag can produce dozens of seeks per second.
        if case .seek = event, case .seek? = entries.last?.event { entries.removeLast() }
        if entries.count == Self.capacity { entries.removeFirst() }
        entries.append(Entry(elapsedSeconds: ProcessInfo.processInfo.systemUptime - start, event: event))
    }

    public func export() throws -> Data {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        // A bad player clock is exactly when we still need the report.
        encoder.nonConformingFloatEncodingStrategy = .convertToString(positiveInfinity: "+inf", negativeInfinity: "-inf", nan: "NaN")
        return try encoder.encode(Report(events: entries))
    }
}
