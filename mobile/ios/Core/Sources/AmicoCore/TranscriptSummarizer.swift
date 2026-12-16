import Foundation

/// Plans bounded model calls without sampling or truncating the transcript. The caller supplies generation.
public enum TranscriptSummarizer {
    public enum Source: Equatable, Sendable { case transcript, excerpt, notes }
    public enum Issue: Error { case noText, invalidResponse }

    // Leave room in the iOS 26 model's 4,096-token context for instructions, schema and output.
    static let sourceBytes = 2_800
    static let noteBytes = 1_000

    public static func summarize(
        _ segments: [TranscriptSegment], isolation: isolated (any Actor)? = #isolation,
        generate: (String, Source) async throws -> String
    ) async throws -> String {
        let chunks = pack(segments.map { $0.text.split(whereSeparator: \.isWhitespace).joined(separator: " ") })
        guard let first = chunks.first else { throw Issue.noText }

        func checked(_ input: String, _ source: Source) async throws -> String {
            try Task.checkCancellation()
            let result = try await generate(input, source).trimmingCharacters(in: .whitespacesAndNewlines)
            try Task.checkCancellation()
            guard !result.isEmpty, result.utf8.count <= noteBytes else { throw Issue.invalidResponse }
            return result
        }

        if chunks.count == 1 { return try await checked(first, .transcript) }
        var notes: [String] = []
        for chunk in chunks { notes.append(try await checked(chunk, .excerpt)) }
        while notes.count > 1 {
            let groups = pack(notes)
            var merged: [String] = []
            // At least two notes fit per group, so each pass reduces the number of notes.
            for group in groups {
                merged.append(try await checked(group, .notes))
            }
            notes = merged
        }
        return notes[0]
    }

    private static func pack(_ lines: [String]) -> [String] {
        var chunks: [String] = []
        var chunk = ""
        var size = 0

        func append(_ text: String, separator: String) {
            let bytes = text.utf8.count
            if size > 0, size + 1 + bytes > sourceBytes {
                chunks.append(chunk)
                chunk = ""
                size = 0
            }
            if size > 0 { chunk += separator; size += 1 }
            chunk += text
            size += bytes
        }

        for line in lines where !line.isEmpty {
            if line.utf8.count <= sourceBytes {
                append(line, separator: "\n")
                continue
            }
            // An unusually long corrected line can span several requests. Prefer word boundaries.
            for word in line.split(separator: " ") {
                if word.utf8.count <= sourceBytes {
                    append(String(word), separator: " ")
                    continue
                }
                var part = ""
                for scalar in word.unicodeScalars {
                    let value = String(scalar)
                    if part.utf8.count + value.utf8.count > sourceBytes {
                        append(part, separator: " ")
                        part = ""
                    }
                    part.unicodeScalars.append(scalar)
                }
                append(part, separator: " ")
            }
        }
        if !chunk.isEmpty { chunks.append(chunk) }
        return chunks
    }
}
