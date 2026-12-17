import AVFoundation
import Foundation

public final class PlaybackSource: Sendable {
    public let url: URL
    private let temporary: Bool

    private init(url: URL, temporary: Bool) {
        self.url = url
        self.temporary = temporary
    }

    deinit { if temporary { try? FileManager.default.removeItem(at: url) } }

    public static func prepare(_ original: URL, in directory: URL = FileManager.default.temporaryDirectory) async throws -> PlaybackSource {
        guard ["ogg", "oga", "opus"].contains(original.pathExtension.lowercased()) else {
            return PlaybackSource(url: original, temporary: false)
        }
        // AVAudioPlayer can advance its clock on an Ogg seek while decoding from zero.
        // Decode sequentially off the UI actor. Keep only one buffer in memory and
        // retain the seekable file only for the lifetime of the reader's player.
        let input = try AVAudioFile(forReading: original)
        let format = input.processingFormat
        guard input.length > 0, let buffer = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: 32_768),
              let pcm = AVAudioFormat(commonFormat: .pcmFormatInt16, sampleRate: format.sampleRate,
                                      channels: format.channelCount, interleaved: true) else {
            throw LocalAudio.AudioError.invalidFormat
        }
        let copy = PlaybackSource(url: directory.appending(path: "amico-playback-\(UUID()).caf"), temporary: true)
        let output = try AVAudioFile(forWriting: copy.url, settings: pcm.settings)
        var remaining = input.length
        while remaining > 0 {
            try Task.checkCancellation()
            try input.read(into: buffer, frameCount: AVAudioFrameCount(min(remaining, Int64(buffer.frameCapacity))))
            guard buffer.frameLength > 0 else { throw LocalAudio.AudioError.invalidFormat }
            try output.write(from: buffer)
            remaining -= Int64(buffer.frameLength)
        }
        return copy
    }
}
