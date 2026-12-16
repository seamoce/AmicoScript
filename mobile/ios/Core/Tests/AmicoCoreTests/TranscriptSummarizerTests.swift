@testable import AmicoCore
import Testing

@Test func shortTranscriptUsesOneModelCall() async throws {
    var calls: [TranscriptSummarizer.Source] = []
    let summary = try await TranscriptSummarizer.summarize([.init(start: 0, end: 1, text: "  Domani  alle nove. ")]) { input, source in
        calls.append(source)
        #expect(input == "Domani alle nove.")
        return " Appuntamento domani alle nove.\n"
    }
    #expect(calls == [.transcript])
    #expect(summary == "Appuntamento domani alle nove.")
}

@Test func longTranscriptPreservesAllSourceTextAndUsesBoundedMergePasses() async throws {
    let oversizedLine = (0..<1_600).map { "caffè\($0)" }.joined(separator: " ")
    let lines = ["Inizio", oversizedLine, "Fine"]
    let segments = lines.enumerated().map { TranscriptSegment(id: $0.offset, start: 0, end: 1, text: $0.element) }
    var excerpts: [String] = []
    var mergeCalls = 0
    let summary = try await TranscriptSummarizer.summarize(segments) { input, source in
        #expect(input.utf8.count <= TranscriptSummarizer.sourceBytes)
        switch source {
        case .excerpt: excerpts.append(input)
        case .notes: mergeCalls += 1
        case .transcript: Issue.record("A long transcript must not be sent in one call")
        }
        return String(repeating: "a", count: 950)
    }
    #expect(excerpts.flatMap { $0.split(whereSeparator: \.isWhitespace) } == lines.flatMap { $0.split(separator: " ") })
    #expect(mergeCalls > 1)
    #expect(summary.utf8.count == 950)
}

@Test func aCancelledGenerationDoesNotReturnEvenWhenTheModelFinishes() async {
    let task = Task {
        try await TranscriptSummarizer.summarize([.init(start: 0, end: 1, text: "A note")]) { _, _ in
            withUnsafeCurrentTask { $0?.cancel() }
            return "The model returned a response after cancellation."
        }
    }
    await #expect(throws: CancellationError.self) { try await task.value }
}

@Test func invalidSummaryDoesNotFallBackToPartialContent() async throws {
    await #expect(throws: TranscriptSummarizer.Issue.invalidResponse) {
        try await TranscriptSummarizer.summarize([.init(start: 0, end: 1, text: "A note")]) { _, _ in " " }
    }
}
