import Foundation

/// The desktop interchange format uses seconds relative to the original recording.
public struct TranscriptWord: Codable, Equatable, Sendable {
    public var word: String
    public var start: Double
    public var end: Double
    public var probability: Double?

    public init(word: String, start: Double, end: Double, probability: Double? = nil) {
        self.word = word
        self.start = start
        self.end = end
        self.probability = probability
    }
}

public struct TranscriptSegment: Codable, Equatable, Identifiable, Sendable {
    public var id: Int
    public var start: Double
    public var end: Double
    public var text: String
    public var speaker: String?
    public var words: [TranscriptWord]?
    public var edited: Bool? = nil

    public init(id: Int = 0, start: Double, end: Double, text: String, speaker: String? = nil,
                words: [TranscriptWord]? = nil) {
        self.id = id
        self.start = start
        self.end = end
        self.text = text
        self.speaker = speaker
        self.words = words
    }
}

public struct Transcript: Codable, Equatable, Sendable {
    public let language: String
    public let duration: Double
    public let numSegments: Int
    public let speakers: [String]
    public let segments: [TranscriptSegment]

    public init(language: String, duration: Double, segments: [TranscriptSegment], includeWords: Bool) {
        self.language = language
        self.duration = duration
        self.numSegments = segments.count
        self.speakers = Set(segments.compactMap(\.speaker).filter { !$0.isEmpty }).sorted()
        self.segments = segments.map {
            var segment = $0
            segment.speaker = segment.speaker ?? ""
            segment.words = includeWords ? segment.words ?? [] : []
            return segment
        }
    }

    enum CodingKeys: String, CodingKey {
        case language, duration, speakers, segments
        case numSegments = "num_segments"
    }
}
