@testable import AmicoCore
import Testing

@Test func notesAreWrittenInTheTranscriptLanguageAndLinkToTheirMoment() async throws {
    let summary = try await TranscriptSummarizer.summarize([
        .init(id: 3, start: 3, end: 4, text: "Dunque, il"),
        .init(id: 4, start: 4, end: 5, text: " comune ci ha dato il permesso. Giulia, parli tu con"),
        .init(id: 5, start: 5, end: 6, text: "il macellaio? Sì, lo chiamo domani mattina."),
        .init(id: 6, start: 6, end: 7, text: "Il muratore costa trecento euro e viene sabato.")
    ]) { request in
        #expect(request.instructions.hasPrefix("Riassumi"))
        #expect(request.input == "Dunque, il comune ci ha dato il permesso. Giulia, parli tu con il macellaio? "
            + "Sì, lo chiamo domani mattina. Il muratore costa trecento euro e viene sabato.")
        return "Ecco:\n- **Giulia** telefonerà al macellaio domani.\n* Il muratore verrà sabato per 300 euro.\n- Xyz qwerty."
    }
    #expect(summary.points == [
        .init(text: "Giulia telefonerà al macellaio domani.", sourceSegmentID: 4, start: 4, isExcerpt: false),
        .init(text: "Il muratore verrà sabato per 300 euro.", sourceSegmentID: 6, start: 6, isExcerpt: false)
    ])
    #expect(!summary.isPartial)
}

@Test func anInventedFigureShowsTheOriginalWords() async throws {
    let summary = try await TranscriptSummarizer.summarize([
        .init(id: 1, start: 1, end: 2, text: "We spent about 8000 euros on the ads."),
        .init(id: 2, start: 2, end: 3, text: "We might need fifteen people across both teams.")
    ]) { _ in "- The ads cost about 8,000 euros.\n- Both teams need 50 people." }
    #expect(summary.points == [
        .init(text: "The ads cost about 8,000 euros.", sourceSegmentID: 1, start: 1, isExcerpt: false),
        .init(text: "We might need fifteen people across both teams.", sourceSegmentID: 2, start: 2, isExcerpt: true)
    ])
}

@Test func longTranscriptsGetBoundedPassesFromBeginningThroughEnd() async throws {
    for text in ["needs a decision from the board today.", String(repeating: "caffè🗓", count: 60), "keeps going without punctuation"] {
        var seen: [Int] = []
        var calls = 0
        let summary = try await TranscriptSummarizer.summarize((1...900).map {
            .init(id: $0, start: Double($0), end: Double($0) + 0.5, text: "Agenda \($0) \(text)")
        }) { request in
            #expect(request.input.utf8.count <= TranscriptSummarizer.sourceBytes)
            calls += 1
            let words = request.input.split(separator: " ")
            let ids = zip(words, words.dropFirst()).compactMap { $0 == "Agenda" ? Int($1) : nil }
            seen += ids
            return "- Agenda \(ids[0]) was discussed."
        }
        #expect(seen.first == 1 && seen.max()! >= 860 && seen.contains { (400...500).contains($0) })
        #expect(calls <= TranscriptSummarizer.maxParts && summary.points.count == calls)
        #expect(summary.points.map(\.start) == summary.points.map(\.start).sorted())
    }
}

@Test func aDeclinedSummaryIsNotAnInvalidResponse() async {
    var calls = 0
    await #expect(throws: TranscriptSummarizer.Issue.declined) {
        try await TranscriptSummarizer.summarize([.init(start: 0, end: 1, text: "A note")]) { _ in
            calls += 1
            return nil
        }
    }
    #expect(calls == 1)
}

@Test func aDeclinedPassIsVisibleAndIsNotRetried() async throws {
    let filler = Array(repeating: "Unrelated background.", count: 110).joined(separator: " ")
    var declined = 0
    let summary = try await TranscriptSummarizer.summarize([
        .init(start: 0, end: 1, text: "Declined passage."),
        .init(start: 1, end: 2, text: filler),
        .init(start: 2, end: 3, text: "The review is open.")
    ]) { request in
        if request.input.contains("Declined passage") { declined += 1; return nil }
        return "- The review remains open."
    }
    #expect(declined == 1)
    #expect(summary.isPartial)
    #expect(summary.points.map(\.text) == ["The review remains open."])
}

@Test func aCancelledGenerationDoesNotReturnEvenWhenTheModelFinishes() async {
    let task = Task {
        try await TranscriptSummarizer.summarize([.init(start: 0, end: 1, text: "A note")]) { _ in
            withUnsafeCurrentTask { $0?.cancel() }
            return "- A short note"
        }
    }
    await #expect(throws: CancellationError.self) { try await task.value }
}

@Test func invalidSummaryDoesNotFallBackToPartialContent() async throws {
    await #expect(throws: TranscriptSummarizer.Issue.invalidResponse) {
        try await TranscriptSummarizer.summarize([.init(start: 0, end: 1, text: "A note")]) { _ in
            "I cannot help with that."
        }
    }
}
