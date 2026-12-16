import AVFoundation
import Foundation

/// Parts are finalized in capture order. After a crash the last, still-open part
/// may be unreadable, but it does not prevent recovery of the earlier parts.
enum RecordingParts {
    private typealias AudioError = LocalAudio.AudioError

    static func files(in directory: URL) -> [URL] {
        let urls = (try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)) ?? []
        return urls.compactMap { url -> (Int, URL)? in
            guard url.pathExtension == "m4a", let index = Int(url.deletingPathExtension().lastPathComponent) else { return nil }
            return (index, url)
        }.sorted { $0.0 < $1.0 }.map(\.1)
    }

    static func assemble(in directory: URL, to destination: URL) async throws {
        let fm = FileManager.default
        if fm.fileExists(atPath: destination.path) { return } // Legacy draft, or already assembled before relaunch.
        let parts = files(in: directory).filter { (try? LocalAudio.duration(at: $0)) != nil }
        guard let first = parts.first else { throw AudioError.invalidFormat }
        if parts.count == 1 {
            try fm.moveItem(at: first, to: destination)
            return
        }

        let composition = AVMutableComposition()
        guard let output = composition.addMutableTrack(withMediaType: .audio, preferredTrackID: kCMPersistentTrackID_Invalid)
        else { throw AudioError.invalidFormat }
        var cursor = CMTime.zero
        for part in parts {
            try Task.checkCancellation()
            let input = AVURLAsset(url: part, options: [AVURLAssetPreferPreciseDurationAndTimingKey: true])
            guard let track = try await input.loadTracks(withMediaType: .audio).first else { throw AudioError.invalidFormat }
            let range = try await track.load(.timeRange)
            try output.insertTimeRange(range, of: track, at: cursor)
            cursor = cursor + range.duration
        }

        // Stage locally; never replace the only copy of a part if export fails.
        let staged = directory.appending(path: ".joined-\(UUID()).m4a")
        defer { try? fm.removeItem(at: staged) }
        guard let export = AVAssetExportSession(asset: composition, presetName: AVAssetExportPresetAppleM4A)
        else { throw AudioError.invalidFormat }
        #if os(macOS)
        if #unavailable(macOS 15) {
            try await exportForMacOS14(export, to: staged)
        } else {
            try await export.export(to: staged, as: .m4a)
        }
        #else
        try await export.export(to: staged, as: .m4a)
        #endif
        _ = try LocalAudio.duration(at: staged)
        try fm.moveItem(at: staged, to: destination)
    }

    #if os(macOS)
    @available(macOS, introduced: 14, obsoleted: 15)
    private static func exportForMacOS14(_ export: AVAssetExportSession, to url: URL) async throws {
        export.outputURL = url
        export.outputFileType = .m4a
        await export.export()
        guard export.status == .completed else { throw export.error ?? AudioError.invalidFormat }
    }
    #endif
}
