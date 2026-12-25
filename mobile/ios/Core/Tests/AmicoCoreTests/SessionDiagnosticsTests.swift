import Foundation
import Testing
@testable import AmicoCore

@MainActor
private func events(_ log: SessionDiagnostics) throws -> [[String: Any]] {
    let report = try #require(JSONSerialization.jsonObject(with: log.export()) as? [String: Any])
    let entries = try #require(report["events"] as? [[String: Any]])
    return try entries.map { try #require($0["event"] as? [String: Any]) }
}

@MainActor @Test func sessionReportIsBoundedAndDoesNotSurviveANewSession() throws {
    let log = SessionDiagnostics()
    log.record(.background)
    for _ in 1..<SessionDiagnostics.capacity { log.record(.active) }
    log.record(.summaryFailed(reason: .contextLimit))
    let report = try events(log)
    #expect(report.count == SessionDiagnostics.capacity)
    #expect(report.first?["active"] != nil)
    let failure = try #require(report.last?["summaryFailed"] as? [String: String])
    #expect(failure["reason"] == "contextLimit")
    #expect(try events(SessionDiagnostics()).isEmpty)
}

@MainActor @Test func reportKeepsTheRequestedAndObservedPositionsEvenWithAnInvalidClock() throws {
    let log = SessionDiagnostics()
    log.record(.background)
    log.record(.active)
    for i in 0...200 { log.record(.seek(target: Double(i), applied: Double(i))) }
    let format = SessionDiagnostics.AudioFormat(rawValue: "private-filename") ?? .other
    log.record(.playRequested(format: format, target: 200, resume: false, reusedPlayer: true))
    log.record(.playStarted(duration: .nan, applied: 0, playerTime: 0))
    log.record(.playbackSample(playerTime: 0.16, playing: true))
    let report = try events(log)
    #expect(report.count == 6)
    let seek = try #require(report[2]["seek"] as? [String: Double])
    #expect(seek["target"] == 200)
    let request = try #require(report[3]["playRequested"] as? [String: Any])
    #expect(request["format"] as? String == "other")
    #expect(request["target"] as? Double == 200)
    let start = try #require(report[4]["playStarted"] as? [String: Any])
    #expect(start["applied"] as? Double == 0)
    #expect(start["duration"] as? String == "NaN")
    #expect(report[5]["playbackSample"] != nil)
}
