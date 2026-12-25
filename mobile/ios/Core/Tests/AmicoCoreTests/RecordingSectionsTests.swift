@testable import AmicoCore
import Foundation
import Testing

@Test func recordingsAreGroupedByDayThenMonth() throws {
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = try #require(TimeZone(identifier: "Europe/Rome"))
    func at(_ year: Int, _ month: Int, _ day: Int, _ hour: Int) throws -> Date {
        try #require(calendar.date(from: DateComponents(year: year, month: month, day: day, hour: hour)))
    }
    func entry(_ name: String, _ date: Date?) -> LibraryRecording {
        LibraryRecording(clip: Clip(id: UUID(), name: name, sha256: "", duration: 1, fileExtension: "m4a", createdAt: date),
                         excerpt: nil, savedSeconds: nil, folderID: nil, tags: [])
    }
    // On the first of the month, yesterday belongs to the month before.
    let sections = RecordingSection.group([
        entry("undated-1", nil), entry("december-2025", try at(2025, 12, 3, 9)), entry("yesterday", try at(2026, 11, 30, 23)),
        entry("morning", try at(2026, 12, 1, 0)), entry("evening", try at(2026, 12, 1, 18)),
        entry("november", try at(2026, 11, 29, 12)), entry("undated-2", nil),
    ], now: try at(2026, 12, 1, 20), calendar: calendar)

    #expect(sections.map(\.period) == [.today, .yesterday, .month(try at(2026, 11, 1, 0)), .month(try at(2025, 12, 1, 0)), .undated])
    #expect(sections.map { $0.recordings.map(\.clip.name) } ==
            [["evening", "morning"], ["yesterday"], ["november"], ["december-2025"], ["undated-1", "undated-2"]])
    #expect(RecordingSection.group([]).isEmpty)
}
