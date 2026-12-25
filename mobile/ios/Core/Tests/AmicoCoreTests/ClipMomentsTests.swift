@testable import AmicoCore
import AVFoundation
import Foundation
import GRDB
import Testing

private func line(_ id: Int, _ start: Double, _ end: Double, _ text: String = "") -> TranscriptSegment {
    TranscriptSegment(id: id, start: start, end: end, text: text)
}

@Test func momentMapsToTheLineThatContainsItOrTheNearestEarlierOne() {
    let lines = [line(1, 2, 5), line(2, 5, 9), line(3, 12, 15)]
    #expect(MomentLines.segment(for: 3, in: lines)?.id == 1)
    // A boundary belongs to the line that starts there.
    #expect(MomentLines.segment(for: 5, in: lines)?.id == 2)
    // Before the first line.
    #expect(MomentLines.segment(for: 0.5, in: lines)?.id == 1)
    // In the gap between two lines.
    #expect(MomentLines.segment(for: 10, in: lines)?.id == 2)
    // After the last line.
    #expect(MomentLines.segment(for: 99, in: lines)?.id == 3)
    #expect(MomentLines.segment(for: 4, in: []) == nil)
}

@Test func momentFollowsItsTimeAcrossDifferentSegmentBoundaries() {
    let clip = UUID()
    let first = ClipMoment(clipID: clip, at: 7, bookmarked: true)
    let second = ClipMoment(clipID: clip, at: 7.5, bookmarked: false, note: "Ask again")
    // The first run had one long line; the new run splits it and renumbers every line.
    let before = [line(0, 0, 4), line(1, 6, 12)]
    let after = [line(10, 0, 3), line(11, 3, 6.9), line(12, 6.9, 7.2), line(13, 7.2, 12)]
    #expect(MomentLines.byLine([second, first], in: before) == [1: [first, second]])
    #expect(MomentLines.byLine([first, second], in: after) == [12: [first], 13: [second]])
}

@Test func momentsRoundTripSurviveANewRunAndGoWithTheirClip() throws {
    let scratch = try momentScratch()
    defer { try? FileManager.default.removeItem(at: scratch) }
    let directory = scratch.appending(path: "app-support")
    let store = try JobStore(directory: directory)
    let clip = try store.importClip(from: momentWAV(in: scratch, duration: 4))
    let other = try store.importClip(from: momentWAV(in: scratch, duration: 2))
    _ = try store.newJob(clip: clip, options: .init(engine: .whisper, includeWords: false))

    let bookmark = try #require(try store.saveMoment(ClipMoment(clipID: clip.id, at: 2.5, bookmarked: true, name: "  Port  ")))
    #expect(bookmark.name == "Port")
    try store.saveMoment(ClipMoment(clipID: clip.id, at: 1, bookmarked: false, note: "Call back"))
    try store.saveMoment(ClipMoment(clipID: other.id, at: 1, bookmarked: true))
    // Blank text is no text, so this moment holds nothing and is not kept.
    #expect(try store.saveMoment(ClipMoment(clipID: clip.id, at: 3, bookmarked: false, note: "  \n ")) == nil)

    // A new transcription of the same recording keeps its moments.
    _ = try store.newJob(clip: clip, options: .init(engine: .parakeet, includeWords: false))
    let reopened = try JobStore(directory: directory)
    var saved = try reopened.moments(clipID: clip.id)
    #expect(saved.map(\.at) == [1, 2.5])
    #expect(saved.map(\.note) == ["Call back", nil])
    #expect(saved[1].bookmarked && saved[1].name == "Port")

    // Removing the bookmark keeps the note; removing both deletes the row.
    var withNote = saved[1]
    withNote.note = "Check the date"
    try reopened.saveMoment(withNote)
    withNote.bookmarked = false
    let kept = try #require(try reopened.saveMoment(withNote))
    #expect(kept.note == "Check the date" && kept.name == nil)
    saved = try reopened.moments(clipID: clip.id)
    var empty = saved[1]
    empty.note = nil
    try reopened.saveMoment(empty)
    #expect(try reopened.moments(clipID: clip.id).count == 1)

    try reopened.deleteClips([clip.id])
    #expect(try reopened.moments(clipID: clip.id).isEmpty)
    #expect(try reopened.moments(clipID: other.id).count == 1)
}

@Test func momentsMigrationUpgradesALibraryWithoutThem() throws {
    let scratch = try momentScratch()
    defer { try? FileManager.default.removeItem(at: scratch) }
    let directory = scratch.appending(path: "app-support")
    let clip = try JobStore(directory: directory).importClip(from: momentWAV(in: scratch, duration: 2))
    // Recreate the previous version's database.
    let queue = try DatabaseQueue(path: directory.appending(path: "Jobs.sqlite").path)
    try queue.write { db in
        try db.execute(sql: "DROP TABLE clip_moments; DELETE FROM grdb_migrations WHERE identifier = 'clip-moments-v1';")
    }
    try queue.close()
    let upgraded = try JobStore(directory: directory)
    #expect(try upgraded.clips().map(\.id) == [clip.id])
    try upgraded.saveMoment(ClipMoment(clipID: clip.id, at: 1, bookmarked: true))
    #expect(try upgraded.moments(clipID: clip.id).count == 1)
}

@Test func momentExportEscapesMarkdownAndKeepsTimeOrder() throws {
    let data = MomentExport.markdown(title: "Interview *draft*", entries: [
        .init(at: 712, speaker: "Me", title: "Note", quote: nil, note: "Call the port\nfor 2024 #numbers"),
        .init(at: 24, speaker: "Maria R.", title: "Container data", quote: "The office, three years ago. <old>",
              note: "Ask for the date."),
        .init(at: 3_725, speaker: nil, title: "- list", quote: "", note: nil),
    ])
    let text = String(decoding: data, as: UTF8.self)
    #expect(text == """
        # Interview \\*draft\\*

        ## 0:24 · Maria R. · Container data

        > The office, three years ago. \\<old\\>

        Ask for the date.

        ## 11:52 · Me · Note

        Call the port\u{20}\u{20}
        for 2024 \\#numbers

        ## 1:02:05 · \\- list

        """)
}

private func momentScratch() throws -> URL {
    let root = FileManager.default.homeDirectoryForCurrentUser.appending(path: "dev/agents/scratch/amicoscript-mobile/tests")
    let url = root.appending(path: UUID().uuidString)
    try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
    return url
}

private func momentWAV(in scratch: URL, duration: Int) throws -> URL {
    let input = scratch.appending(path: "input-\(UUID().uuidString).wav")
    let format = try #require(AVAudioFormat(standardFormatWithSampleRate: 16_000, channels: 1))
    let samples = try #require(AVAudioPCMBuffer(pcmFormat: format, frameCapacity: 16_000))
    let file = try AVAudioFile(forWriting: input, settings: format.settings)
    samples.frameLength = 16_000
    let values = try #require(samples.floatChannelData?[0])
    for frame in 0..<16_000 { values[frame] = 0.5 }
    for _ in 0..<duration { try file.write(from: samples) }
    return input
}
