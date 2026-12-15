import Foundation

public enum TranscriptFormat: String, CaseIterable, Identifiable, Sendable {
    case json, txt, srt

    public var id: String { rawValue }

    func render(_ transcript: Transcript, includeTimes: Bool) throws -> Data {
        switch self {
        case .json:
            let encoder = JSONEncoder()
            encoder.outputFormatting = [.prettyPrinted, .sortedKeys, .withoutEscapingSlashes]
            return try encoder.encode(transcript)
        case .txt:
            let lines = transcript.segments.map { (includeTimes ? "[\(tc($0.start))] " : "") + caption($0) }
            return Data(lines.joined(separator: "\n").utf8)
        case .srt:
            let cues = transcript.segments.enumerated().map { index, segment in
                "\(index + 1)\n\(tc(segment.start)) --> \(tc(segment.end))\n\(caption(segment))\n"
            }
            return Data(cues.joined(separator: "\n").utf8)
        }
    }

    private func tc(_ seconds: Double) -> String {
        let millis = Int((max(0, seconds) * 1000).rounded())
        return String(format: "%02d:%02d:%02d,%03d", millis / 3_600_000, millis / 60_000 % 60,
                      millis / 1000 % 60, millis % 1000)
    }

    private func caption(_ segment: TranscriptSegment) -> String {
        let prefix = segment.speaker.flatMap { $0.isEmpty ? nil : "[\($0)] " } ?? ""
        return (prefix + segment.text).split(whereSeparator: \.isNewline).joined(separator: " ")
    }
}
