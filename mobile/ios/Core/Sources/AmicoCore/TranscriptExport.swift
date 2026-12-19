import Foundation

public enum TranscriptFormat: String, CaseIterable, Identifiable, Sendable {
    case json, txt, srt, markdown = "md"

    public var id: String { rawValue }

    func render(_ transcript: Transcript, includeTimes: Bool, title: String?) throws -> Data {
        switch self {
        case .json:
            let encoder = JSONEncoder()
            encoder.outputFormatting = [.prettyPrinted, .sortedKeys, .withoutEscapingSlashes]
            return try encoder.encode(transcript)
        case .txt:
            let lines = transcript.segments.map { (includeTimes ? "[\(tc($0.start))] " : "") + caption($0) }
            return Data(lines.joined(separator: "\n").utf8)
        case .markdown:
            var paragraphs = title.map { ["# \(markdownText($0))"] } ?? []
            for segment in transcript.segments {
                let text = caption(segment).trimmingCharacters(in: .whitespacesAndNewlines)
                guard !text.isEmpty else { continue }
                let timestamp = includeTimes ? "`\(tc(segment.start).replacingOccurrences(of: ",", with: "."))` " : ""
                paragraphs.append(timestamp + markdownText(text))
            }
            return Data((paragraphs.joined(separator: "\n\n") + "\n").utf8)
        case .srt:
            let cues = transcript.segments.enumerated().map { index, segment in
                "\(index + 1)\n\(tc(segment.start)) --> \(tc(segment.end))\n\(caption(segment))\n"
            }
            return Data(cues.joined(separator: "\n").utf8)
        }
    }

    private func markdownText(_ text: String) -> String { MarkdownText.escape(text) }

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

enum MarkdownText {
    /// Keep spoken punctuation and user-entered titles literal in a Markdown reader.
    static func escape(_ text: String) -> String {
        let punctuation = Set("\\`*_[]<>#|~&")
        let line = text.split(whereSeparator: \.isNewline).joined(separator: " ")
        let escaped = line.reduce(into: "") { result, character in
            if punctuation.contains(character) { result.append("\\") }
            result.append(character)
        }
        // Escape list markers without changing ordinary periods, hyphens, or parentheses.
        if let marker = escaped.range(of: #"^(?:[+-](?=\s)|[0-9]{1,9}[.)](?=\s|$)|-{3,}$)"#, options: .regularExpression) {
            var result = escaped
            result.insert("\\", at: escaped.index(before: marker.upperBound))
            return result
        }
        return escaped
    }
}
