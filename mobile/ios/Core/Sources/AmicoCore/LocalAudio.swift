import AVFoundation
import Accelerate
import Foundation

public enum LocalAudio {
    public static let sampleRate = 16_000.0

    public static func duration(at url: URL) throws -> Double {
        let file = try AVAudioFile(forReading: url)
        let format = file.processingFormat
        let duration = Double(file.length) / format.sampleRate
        guard duration.isFinite, duration > 0, (1...8).contains(format.channelCount),
              (1_000...192_000).contains(format.sampleRate) else { throw AudioError.invalidFormat }
        return duration
    }

    /// Peak magnitudes in time order, without retaining decoded audio or mixing channels.
    public static func waveformPeaks(at url: URL, seconds: ClosedRange<Double>? = nil, limit: Int = 384) throws -> [Float] {
        let file = try AVAudioFile(forReading: url, commonFormat: .pcmFormatFloat32, interleaved: false)
        let format = file.processingFormat
        let rate = format.sampleRate
        guard rate.isFinite, rate > 0 else { throw AudioError.invalidFormat }
        let duration = Double(file.length) / rate
        func frame(at time: Double) -> AVAudioFramePosition {
            let clamped = max(0, min(time, duration))
            return clamped >= duration ? file.length : AVAudioFramePosition((clamped * rate).rounded())
        }
        let start = frame(at: seconds?.lowerBound ?? 0)
        let end = frame(at: seconds?.upperBound ?? duration)
        guard end > start, limit > 0 else { return [] }
        let count = min(end - start, AVAudioFramePosition(limit))
        guard let buffer = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: 32_768), let channels = buffer.floatChannelData
        else { throw AudioError.invalidFormat }

        let (width, remainder) = (end - start).quotientAndRemainder(dividingBy: count)
        var peaks: [Float] = []
        peaks.reserveCapacity(Int(count))
        file.framePosition = start
        for index in 0..<count {
            var remaining = width + (index < remainder ? 1 : 0)
            var peak: Float = 0
            while remaining > 0 {
                try Task.checkCancellation()
                try file.read(into: buffer, frameCount: AVAudioFrameCount(min(remaining, AVAudioFramePosition(buffer.frameCapacity))))
                // Compressed input can reach EOF slightly before its reported length.
                guard buffer.frameLength > 0 else { break }
                for channel in 0..<Int(format.channelCount) {
                    var magnitude: Float = 0
                    vDSP_maxmgv(channels[channel], 1, &magnitude, vDSP_Length(buffer.frameLength))
                    if magnitude.isFinite { peak = max(peak, magnitude) }
                }
                remaining -= AVAudioFramePosition(buffer.frameLength)
            }
            peaks.append(min(1, peak))
        }
        return peaks
    }

    static func samples(at url: URL, from start: Double, to end: Double) throws -> [Float] {
        let file = try AVAudioFile(forReading: url, commonFormat: .pcmFormatFloat32, interleaved: false)
        let rate = file.processingFormat.sampleRate
        let startFrame = min(file.length, AVAudioFramePosition((start * rate).rounded()))
        let endFrame = min(file.length, AVAudioFramePosition((end * rate).rounded()))
        let count = AVAudioFrameCount(endFrame - startFrame)
        guard count > 0,
              let input = AVAudioPCMBuffer(pcmFormat: file.processingFormat, frameCapacity: min(count, 32_768)),
              let monoFormat = AVAudioFormat(standardFormatWithSampleRate: rate, channels: 1),
              let mono = AVAudioPCMBuffer(pcmFormat: monoFormat, frameCapacity: count),
              let monoChannel = mono.floatChannelData?[0] else { throw AudioError.invalidFormat }
        file.framePosition = startFrame
        guard let channels = input.floatChannelData else { throw AudioError.invalidFormat }
        let channelCount = Int(input.format.channelCount)
        var copied: AVAudioFrameCount = 0
        // AVAudioFile may return fewer frames than requested even before EOF.
        while copied < count {
            try Task.checkCancellation()
            try file.read(into: input, frameCount: min(count - copied, input.frameCapacity))
            guard input.frameLength > 0 else { throw AudioError.invalidFormat }
            for index in 0..<Int(input.frameLength) {
                var sum: Float = 0
                for channel in 0..<channelCount { sum += channels[channel][index] }
                monoChannel[Int(copied) + index] = sum / Float(channelCount)
            }
            copied += input.frameLength
        }
        mono.frameLength = copied
        let length = Int(copied)
        if rate == sampleRate { return Array(UnsafeBufferPointer(start: monoChannel, count: length)) }

        guard let format = AVAudioFormat(standardFormatWithSampleRate: sampleRate, channels: 1),
              let converter = AVAudioConverter(from: monoFormat, to: format),
              let output = AVAudioPCMBuffer(pcmFormat: format,
                                            frameCapacity: AVAudioFrameCount(ceil(Double(length) * sampleRate / rate)) + 32)
        else { throw AudioError.invalidFormat }
        var supplied = false
        var conversionError: NSError?
        let status = converter.convert(to: output, error: &conversionError) { _, flag in
            if supplied {
                flag.pointee = .endOfStream
                return nil
            }
            supplied = true
            flag.pointee = .haveData
            return mono
        }
        if let conversionError { throw conversionError }
        guard status != .error, let samples = output.floatChannelData?[0], output.frameLength > 0
        else { throw AudioError.invalidFormat }
        return Array(UnsafeBufferPointer(start: samples, count: Int(output.frameLength)))
    }

    private enum AudioError: LocalizedError {
        case invalidFormat
        var errorDescription: String? { "The file has no readable audio or uses an unsupported format." }
    }
}
