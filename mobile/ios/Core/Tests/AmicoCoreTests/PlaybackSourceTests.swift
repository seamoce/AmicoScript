#if os(macOS)
import AVFoundation
import Foundation
import Testing
@testable import AmicoCore

private let ffmpeg = (ProcessInfo.processInfo.environment["PATH"] ?? "").split(separator: ":")
    .map { URL(fileURLWithPath: String($0)).appending(path: "ffmpeg") }
    .first { FileManager.default.isExecutableFile(atPath: $0.path) }

@Test(.enabled(if: ffmpeg != nil, "Creating the synthetic Ogg Opus fixture requires ffmpeg"))
func oggSeekPlaysTheRequestedSoundNotJustTheRequestedTime() async throws {
    let fm = FileManager.default
    let folder = fm.homeDirectoryForCurrentUser.appending(path: "dev/agents/scratch/amicoscript-mobile/tests/\(UUID())")
    try fm.createDirectory(at: folder, withIntermediateDirectories: true)
    defer { try? fm.removeItem(at: folder) }
    let original = folder.appending(path: "marker.ogg")
    let generator = Process()
    generator.executableURL = try #require(ffmpeg)
    generator.arguments = ["-loglevel", "error", "-f", "lavfi", "-i", "sine=frequency=330:sample_rate=48000:duration=5.2935",
                           "-af", "volume='if(lt(t,2),0.002,0.12)':eval=frame", "-c:a", "libopus", original.path]
    try generator.run()
    generator.waitUntilExit()
    try #require(generator.terminationStatus == 0)

    let copy: URL
    do {
        let source = try await PlaybackSource.prepare(original, in: folder)
        copy = source.url
        defer { withExtendedLifetime(source) {} }
        let player = try AVAudioPlayer(contentsOf: copy)
        player.volume = 0
        player.isMeteringEnabled = true
        player.currentTime = 3
        try #require(player.play())
        defer { player.stop() }
        try await Task.sleep(for: .milliseconds(500))
        player.updateMeters()
        #expect(player.currentTime >= 3)
        // Meter the decoded signal: Ogg can report 3.5 s while outputting the -71 dB intro.
        #expect(player.averagePower(forChannel: 0) > -50)
        #expect(abs(player.duration - 5.2935) < 0.02)
    }
    #expect(!fm.fileExists(atPath: copy.path))
    #expect(fm.fileExists(atPath: original.path))
}
#endif
