@testable import AmicoCore
import Testing

@Test func aFigureKeepsTheOriginalWordingAndPlaybackPosition() async throws {
    let summary = try await TranscriptSummarizer.summarize([
        .init(id: 50, start: 45, end: 49, text: "We might need fifteen people across both teams.")
    ]) { request in
        guard case .extract(let text, _) = request else { throw TranscriptSummarizer.Issue.invalidResponse }
        #expect(text == "[1] We might need fifteen people across both teams.")
        return .drafts([.init(text: "We will hire 15 hardware engineers.", firstLine: 1, lastLine: 1)])
    }
    #expect(summary.points.map(\.text) == ["We might need fifteen people across both teams."])
    #expect(summary.points.first?.sourceSegmentID == 50)
    #expect(summary.points.first?.start == 45)
    #expect(summary.points.first?.isExcerpt == true)
    #expect(!summary.isPartial)
}

@Test func unsupportedReferencesAndFiguresCannotBecomeSummaryPoints() async throws {
    let summary = try await TranscriptSummarizer.summarize([
        .init(start: 0, end: 1, text: "  La  revisione è ancora aperta. "),
        .init(start: 1, end: 2, text: "Non hanno ancora scelto il responsabile.")
    ]) { request in
        guard case .extract(let input, let limit) = request else { throw TranscriptSummarizer.Issue.invalidResponse }
        #expect(input == "[1] La revisione è ancora aperta.\n[2] Non hanno ancora scelto il responsabile.")
        #expect(limit == 3)
        return .drafts([
            .init(text: "La revisione è aperta.", firstLine: 1, lastLine: 1),
            .init(text: "Il team assume 15 ingegneri.", firstLine: 2, lastLine: 2),
            .init(text: "Il lancio è approvato.", firstLine: 2, lastLine: 3)
        ])
    }
    #expect(summary.points.map(\.text) == ["La revisione è aperta."])
    #expect(summary.points.first?.isExcerpt == false)
}

@Test func longTranscriptPreservesAllSourceTextAndSelectsWithoutRewritingPoints() async throws {
    let oversizedLine = (0..<4_000).map { "caffè\($0)" }.joined(separator: " ")
    let segments: [TranscriptSegment] = [
        .init(id: 11, start: 0, end: 2, text: "Inizio importante"),
        .init(id: 22, start: 10, end: 30, text: oversizedLine),
        .init(id: 33, start: 40, end: 41, text: "Fine importante")
    ]
    var supplied: [String] = []
    var selections = 0
    var originals: Set<String> = []
    let summary = try await TranscriptSummarizer.summarize(segments) { request in
        switch request {
        case .extract(let input, let limit):
            #expect(input.utf8.count <= TranscriptSummarizer.sourceBytes)
            #expect(limit > 0)
            let lines = input.split(separator: "\n")
            let drafts = lines.map { line -> TranscriptSummarizer.Draft in
                let words = line.split(separator: " ", maxSplits: 1)
                let id = Int(words[0].dropFirst().dropLast())!
                let original = String(words[1])
                supplied.append(original)
                originals.insert(original)
                return .init(text: original, firstLine: id, lastLine: id, quoteSource: true)
            }
            return .drafts(Array(drafts.prefix(limit)))
        case .select(let input, let limit):
            #expect(input.utf8.count <= TranscriptSummarizer.sourceBytes)
            selections += 1
            let ids = input.split(separator: "\n").compactMap { line in
                line.firstIndex(of: "]").flatMap { Int(line[line.index(after: line.startIndex)..<$0]) }
            }
            return .selection(Array(ids.reversed().prefix(limit)) + [100_000])
        }
    }
    #expect(supplied.joined(separator: " ") == segments.map(\.text).joined(separator: " "))
    #expect(selections > 1)
    #expect(summary.points.count > 8 && summary.points.count <= 12)
    #expect(summary.points.allSatisfy { originals.contains($0.text) })
    #expect(summary.points.map(\.start) == summary.points.map(\.start).sorted())
}

@Test func aDeclinedSummaryIsNotAnInvalidResponse() async {
    var calls = 0
    await #expect(throws: TranscriptSummarizer.Issue.declined) {
        try await TranscriptSummarizer.summarize([.init(start: 0, end: 1, text: "A note")]) { _ in
            calls += 1
            return .skipped
        }
    }
    #expect(calls == 1)
}

@Test func aDeclinedPassIsVisibleAndIsNotRetriedOrSummarized() async throws {
    let filler = Array(repeating: "Unrelated background", count: 170).joined(separator: " ")
    var declined = 0
    let summary = try await TranscriptSummarizer.summarize([
        .init(start: 0, end: 1, text: "Declined passage"),
        .init(start: 1, end: 2, text: filler),
        .init(start: 2, end: 3, text: "The review is open.")
    ]) { request in
        guard case .extract(let text, _) = request else { throw TranscriptSummarizer.Issue.invalidResponse }
        if text.contains("Declined passage") { declined += 1; return .skipped }
        let line = try #require(text.split(separator: "\n").last { $0.hasSuffix("The review is open.") })
        let id = try #require(Int(line.dropFirst().prefix(while: { $0 != "]" })))
        return .drafts([.init(text: "The review is open.", firstLine: id, lastLine: id)])
    }
    #expect(declined == 1)
    #expect(summary.isPartial)
    #expect(summary.points.map(\.text) == ["The review is open."])
}

@Test func aCancelledGenerationDoesNotReturnEvenWhenTheModelFinishes() async {
    let task = Task {
        try await TranscriptSummarizer.summarize([.init(start: 0, end: 1, text: "A note")]) { _ in
            withUnsafeCurrentTask { $0?.cancel() }
            return .drafts([.init(text: "A note", firstLine: 1, lastLine: 1)])
        }
    }
    await #expect(throws: CancellationError.self) { try await task.value }
}

@Test func invalidSummaryDoesNotFallBackToPartialContent() async throws {
    await #expect(throws: TranscriptSummarizer.Issue.invalidResponse) {
        try await TranscriptSummarizer.summarize([.init(start: 0, end: 1, text: "A note")]) { _ in
            .drafts([.init(text: " ", firstLine: 1, lastLine: 1)])
        }
    }
}
