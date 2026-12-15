import Foundation

/// Loaded on-device decoder. Input is one bounded window of mono 16 kHz PCM;
/// output timestamps are relative to that window. Implementations cooperate with task cancellation.
public protocol WindowDecoder: Sendable {
    func decode(_ samples: [Float], options: TranscriptionOptions) async throws -> DecodedWindow
}

public struct DecodedWindow: Sendable {
    public var segments: [TranscriptSegment]
    public var language: String?

    public init(segments: [TranscriptSegment], language: String? = nil) {
        self.segments = segments
        self.language = language
    }
}

public struct TranscriptionRunner: Sendable {
    // Keep the entire input <= Whisper's native 30-second window. Parakeet
    // uses its own overlapping 15-second windows inside this same input.
    public static let stride = 26.0
    public static let context = 2.0
    public static let checkpointVersion = 1

    private let store: JobStore

    public init(store: JobStore) { self.store = store }

    /// Audio URL is the durable local copy. Reports progress only after each atomic
    /// checkpoint; a thrown error (including cancellation) leaves the job resumable.
    public func run(
        audioURL: URL,
        jobID: UUID,
        decoder: any WindowDecoder,
        observe: @Sendable (Job, [TranscriptSegment]) async -> Void = { _, _ in }
    ) async throws -> Job {
        var job = try store.job(jobID)
        guard job.checkpointVersion == Self.checkpointVersion else { throw JobError.checkpointVersion }
        let count = Self.windowCount(duration: job.duration)
        while job.nextWindow < count {
            try Task.checkCancellation()
            let clock = ContinuousClock()
            let started = clock.now
            let start = Double(job.nextWindow) * Self.stride
            let end = min(job.duration, start + Self.stride)
            let readStart = max(0, start - Self.context)
            let readEnd = min(job.duration, end + Self.context)
            let samples = try LocalAudio.samples(at: audioURL, from: readStart, to: readEnd)
            try Task.checkCancellation()
            let decoded = try await decoder.decode(samples, options: job.options)
            try Task.checkCancellation()
            let prior = try store.seamContext(jobID: jobID, after: start - Self.context)
            let stitched = Self.stitch(decoded.segments, offset: readStart, readEnd: readEnd,
                                       owned: start..<end, prior: prior, firstID: job.segmentCount)
            try Task.checkCancellation()
            job = try store.checkpoint(job: job, segments: stitched.segments, deferred: stitched.deferred,
                                       language: decoded.language, seconds: started.duration(to: clock.now).secondsValue)
            await observe(job, stitched.segments)
        }
        return job
    }

    public static func windowCount(duration: Double) -> Int { Int(ceil(duration / stride)) }

    private static func stitch(
        _ segments: [TranscriptSegment], offset: Double, readEnd: Double,
        owned: Range<Double>, prior: (saved: [TranscriptWord], deferred: [TranscriptWord]), firstID: Int
    ) -> (segments: [TranscriptSegment], deferred: [TranscriptWord]) {
        func valid(_ start: Double, _ end: Double) -> Bool {
            start.isFinite && end.isFinite && end >= start && end >= 0 && start < readEnd - offset
        }
        func absolute(_ time: Double) -> Double { min(readEnd, max(offset, offset + time)) }
        func owns(_ start: Double, _ end: Double) -> Bool {
            let midpoint = (start + end) / 2
            return owned.contains(midpoint)
        }
        var output: [TranscriptSegment] = []
        var candidates = prior.deferred
        var deferred: [TranscriptWord] = []
        var atSeam = true
        for var segment in segments.sorted(by: { $0.start < $1.start }) {
            if let words = segment.words, !words.isEmpty {
                var kept: [TranscriptWord] = []
                for var word in words where valid(word.start, word.end) {
                    word.word = word.word.trimmingCharacters(in: .whitespacesAndNewlines)
                    guard !word.word.isEmpty else { continue }
                    word.start = absolute(word.start)
                    word.end = absolute(word.end)
                    let midpoint = (word.start + word.end) / 2
                    if midpoint >= owned.upperBound {
                        if midpoint < readEnd { deferred.append(word) }
                        continue
                    }
                    let nearStart = atSeam && word.start < owned.lowerBound + context
                    if nearStart && prior.saved.contains(where: { equivalent($0, word) }) { continue }
                    if midpoint < owned.lowerBound {
                        // Both decodes heard this word but jitter put each midpoint
                        // outside its own window. Keep the prior right-context estimate.
                        if nearStart, let index = candidates.firstIndex(where: { equivalent($0, word) }) {
                            kept.append(candidates.remove(at: index))
                        }
                        continue
                    }
                    atSeam = false
                    kept.append(word)
                }
                guard let first = kept.first, let last = kept.last else { continue }
                segment.start = first.start
                segment.end = max(first.end, last.end)
                // Preserve decoder punctuation/spacing on segments that didn't need a trim.
                if kept.count != words.count || segment.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    segment.text = kept.map(\.word).joined(separator: " ")
                }
                segment.words = kept
            } else {
                guard valid(segment.start, segment.end) else { continue }
                segment.start = absolute(segment.start)
                segment.end = absolute(segment.end)
                guard owns(segment.start, segment.end) else { continue }
                atSeam = false
            }
            segment.text = segment.text.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !segment.text.isEmpty else { continue }
            segment.id = firstID + output.count
            output.append(segment)
        }
        return (output, deferred)
    }

    private static func equivalent(_ previous: TranscriptWord, _ current: TranscriptWord) -> Bool {
        // A genuine repetition with disjoint timing is not a duplicate. Allow
        // slight timestamp jitter only when the two estimates actually overlap.
        guard min(previous.end, current.end) > max(previous.start, current.start),
              abs(previous.start - current.start) < 0.6 else { return false }
        func key(_ text: String) -> String {
            String(text.lowercased().filter { $0.isLetter || $0.isNumber })
        }
        let previousKey = key(previous.word)
        return !previousKey.isEmpty && previousKey == key(current.word)
    }
}

extension Duration {
    public var secondsValue: Double {
        Double(components.seconds) + Double(components.attoseconds) / 1e18
    }
}
