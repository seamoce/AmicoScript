import Foundation

/// A reader note with a playback anchor taken from the saved transcript, not the model.
public struct SummaryPoint: Codable, Equatable, Sendable {
    public let text: String
    public let sourceSegmentID: Int
    public let start: Double
    public let isExcerpt: Bool
}

public struct SummaryNotes: Codable, Equatable, Sendable {
    public let points: [SummaryPoint]
    public let isPartial: Bool
}

/// Plans bounded model calls and keeps evidence attached through selection. The caller supplies generation.
public enum TranscriptSummarizer {
    public enum Request: Sendable {
        case extract(String, limit: Int)
        case select(String, limit: Int)
    }

    public struct Draft: Sendable {
        public let text: String
        public let firstLine: Int
        public let lastLine: Int
        public let quoteSource: Bool
        public let importance: Int

        public init(text: String, firstLine: Int, lastLine: Int, quoteSource: Bool = false, importance: Int = 1) {
            self.text = text
            self.firstLine = firstLine
            self.lastLine = lastLine
            self.quoteSource = quoteSource
            self.importance = importance
        }
    }

    public enum Response: Sendable {
        case drafts([Draft])
        case selection([Int])
        /// The on-device model declined this input. Do not retry it or call another provider.
        case skipped
    }

    public enum Issue: Error { case noText, invalidResponse, declined }

    // Reserve room in the 4,096-token context for instructions, schema and output.
    static let sourceBytes = 2_800
    private static let lineBytes = 500
    private static let pointBytes = 650

    public static func summarize(
        _ segments: [TranscriptSegment], isolation: isolated (any Actor)? = #isolation,
        generate: (Request) async throws -> Response
    ) async throws -> SummaryNotes {
        let lines = segments.flatMap { segment in
            pieces(segment.text).map { Line(text: $0, segment: segment) }
        }.enumerated().map { Numbered(id: $0.offset + 1, value: $0.element, text: $0.element.text) }
        let chunks = pack(lines)
        guard !chunks.isEmpty else { throw Issue.noText }

        func checked(_ request: Request) async throws -> Response {
            try Task.checkCancellation()
            let response = try await generate(request)
            try Task.checkCancellation()
            return response
        }

        // Give each part of a long recording its own space. Early topics shouldn't crowd
        // later outcomes out of the summary just because there are more notes about them.
        let sectionCount = min(chunks.count >= 12 ? 6 : 4, chunks.count)
        var sections = [[Candidate]](repeating: [], count: sectionCount)
        var seen = Set<String>()
        var declined = false
        var discardedDrafts = false
        let extractionLimit = chunks.count == 1 ? 3 : 4
        for (index, chunk) in chunks.enumerated() {
            let response = try await checked(.extract(render(chunk), limit: extractionLimit))
            if case .skipped = response { declined = true; continue }
            guard case .drafts(let drafts) = response else { throw Issue.invalidResponse }
            let groundedPoints = drafts.compactMap { draft in
                grounded(draft, in: chunk).map { Candidate(point: $0, draft: draft) }
            }
            if !drafts.isEmpty && groundedPoints.isEmpty { discardedDrafts = true }
            let section = index * sectionCount / chunks.count
            for candidate in groundedPoints.prefix(extractionLimit) {
                if seen.insert(candidate.point.text.lowercased()).inserted { sections[section].append(candidate) }
            }
        }

        var points: [SummaryPoint] = []
        let limit = sectionCount == 1 ? 3 : 2
        for section in sections {
            let ranked = section.sorted { $0.importance > $1.importance }
            var candidates = ranked.enumerated().map {
                Numbered(id: $0.offset + 1, value: $0.element.point, text: $0.element.selectionText)
            }
            while candidates.count > limit {
                let groups = pack(candidates)
                var retained: [Numbered<SummaryPoint>] = []
                for group in groups {
                    if group.count == 1 {
                        retained += group
                        continue
                    }
                    // Each multi-item intermediate group shrinks, without rewriting anything.
                    let keep = groups.count == 1 ? limit : min(4, group.count - 1)
                    let response = try await checked(.select(render(group), limit: keep))
                    if case .skipped = response { declined = true; continue }
                    guard case .selection(let ids) = response else { throw Issue.invalidResponse }
                    var unique = Set<Int>()
                    let selected = ids.filter { unique.insert($0).inserted }
                        .compactMap { id in group.first { $0.id == id } }.prefix(keep)
                    guard !selected.isEmpty else { throw Issue.invalidResponse }
                    retained += selected
                }
                candidates = retained
            }
            points += candidates.sorted {
                ($0.value.start, $0.id) < ($1.value.start, $1.id)
            }.map(\.value)
        }
        guard !points.isEmpty else { throw declined ? Issue.declined : Issue.invalidResponse }
        return SummaryNotes(points: points, isPartial: declined || discardedDrafts)
    }

    private struct Candidate {
        let point: SummaryPoint
        let importance: Int
        let selectionText: String

        init(point: SummaryPoint, draft: Draft) {
            self.point = point
            importance = min(3, max(1, draft.importance))
            // Rank paraphrases for readability even when the displayed point must quote the source.
            // This text is never shown to the reader; selecting it cannot rewrite the saved point.
            let label = draft.text.split(whereSeparator: \.isWhitespace).joined(separator: " ")
            selectionText = "(priority \(importance)) " + (label.utf8.count <= pointBytes ? label : point.text)
        }
    }

    private struct Line {
        let text: String
        let segment: TranscriptSegment
    }

    private struct Numbered<Value> {
        let id: Int
        let value: Value
        let text: String

        var rendered: String { "[\(id)] \(text)" }
    }

    private static func render<Value>(_ items: [Numbered<Value>]) -> String {
        items.map(\.rendered).joined(separator: "\n")
    }

    private static func pack<Value>(_ items: [Numbered<Value>]) -> [[Numbered<Value>]] {
        var groups: [[Numbered<Value>]] = []
        var group: [Numbered<Value>] = []
        var bytes = 0
        for item in items {
            let cost = item.rendered.utf8.count + 1
            if !group.isEmpty, bytes + cost > sourceBytes {
                groups.append(group)
                group = []
                bytes = 0
            }
            group.append(item)
            bytes += cost
        }
        if !group.isEmpty { groups.append(group) }
        return groups
    }

    private static func grounded(_ draft: Draft, in chunk: [Numbered<Line>]) -> SummaryPoint? {
        guard let first = chunk.firstIndex(where: { $0.id == draft.firstLine }),
              let last = chunk.firstIndex(where: { $0.id == draft.lastLine }),
              last >= first, last - first < 3 else { return nil }
        let source = chunk[first...last].map(\.value.text).joined(separator: " ")
        let text = draft.text.split(whereSeparator: \.isWhitespace).joined(separator: " ")
        guard !text.isEmpty else { return nil }
        let sourceHasFigure = hasFigure(source)
        // Never render a paraphrased figure, even if its digits match the source: the model
        // can still attach the right number to the wrong measurement or lose the qualifier.
        guard sourceHasFigure || !hasFigure(text) else { return nil }
        let quote = draft.quoteSource || sourceHasFigure
        let output = quote ? source : text
        guard output.utf8.count <= pointBytes else { return nil }
        let segment = chunk[first].value.segment
        guard segment.start.isFinite, segment.start >= 0 else { return nil }
        return SummaryPoint(text: output, sourceSegmentID: segment.id, start: segment.start, isExcerpt: quote)
    }

    // Digits in any script, plus common spoken figures for English and Italian transcript text.
    private static func hasFigure(_ text: String) -> Bool {
        let figures = #"\p{N}|%|\b(?:zero|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety|hundred|thousand|million|billion|percent|uno|una|due|tre|quattro|cinque|sei|sette|otto|nove|dieci|undici|dodici|tredici|quattordici|quindici|sedici|diciassette|diciotto|diciannove|vent\p{L}*|trent\p{L}*|quarant\p{L}*|cinquant\p{L}*|sessant\p{L}*|settant\p{L}*|ottant\p{L}*|novant\p{L}*|cent\p{L}*|mille|mila|milion\p{L}*|miliard\p{L}*)\b"#
        return text.range(of: figures, options: [.regularExpression, .caseInsensitive]) != nil
    }

    private static func pieces(_ text: String) -> [String] {
        var output: [String] = []
        var line = ""
        var bytes = 0
        func flush() {
            if !line.isEmpty { output.append(line) }
            line = ""
            bytes = 0
        }
        for word in text.split(whereSeparator: \.isWhitespace) {
            let cost = word.utf8.count
            if bytes + 1 + cost > lineBytes { flush() }
            if cost <= lineBytes {
                if !line.isEmpty { line += " "; bytes += 1 }
                line += word
                bytes += cost
            } else {
                for scalar in word.unicodeScalars {
                    let cost = scalar.utf8.count
                    if bytes + cost > lineBytes { flush() }
                    line.unicodeScalars.append(scalar)
                    bytes += cost
                }
            }
        }
        flush()
        return output
    }
}
