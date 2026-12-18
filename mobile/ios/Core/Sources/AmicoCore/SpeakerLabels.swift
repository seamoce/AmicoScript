import Foundation

public struct VoiceTurn: Codable, Equatable, Sendable {
    public let start: Double
    public let end: Double
    public let voice: String

    public init(start: Double, end: Double, voice: String) {
        self.start = start; self.end = end; self.voice = voice
    }

    func overlap(_ start: Double, _ end: Double) -> Double { max(0, min(self.end, end) - max(self.start, start)) }
}

/// Derived independently of checkpoints. Empty name represents the localized “Me”.
public struct SpeakerLabels: Codable, Equatable, Sendable {
    struct Override: Codable, Equatable, Sendable {
        let line: Int
        let turn: VoiceTurn
    }

    public private(set) var voices: [String]
    public private(set) var turns: [VoiceTurn]
    public private(set) var assignments: [Int: String]
    public private(set) var names: [String: String]
    public var confirmed: Bool
    private var overrides: [Override]
    private var merged: Set<String>

    static let noVoices = Self(voices: [], turns: [], assignments: [:], names: [:], confirmed: false, overrides: [], merged: [])

    /// Inference IDs are arbitrary. Match the new clusters to the previous result by shared audio time,
    /// and carry explicit line edits across ASR versions by their original time spans, not line IDs.
    public static func build(turns input: [VoiceTurn], lines: [TranscriptSegment], people: [String]?,
                             previous: SpeakerLabels? = nil, sameVersion: Bool = false) -> Self? {
        let raw = input.filter { $0.start.isFinite && $0.end.isFinite && $0.end > $0.start }.sorted { $0.start < $1.start }
        let detected = raw.map(\.voice).uniqued()
        guard detected.count > 1, !lines.isEmpty else { return nil }
        var mapping: [String: String] = [:]
        if let previous {
            var scores: [String: [String: Double]] = [:]
            let index = TurnIndex(previous.turns)
            for turn in raw {
                for (id, time) in index.totals(turn.start, turn.end) { scores[turn.voice, default: [:]][id, default: 0] += time }
            }
            let pairs = detected.flatMap { new in previous.voices.compactMap { old in
                scores[new]?[old].map { (new, old, $0) }
            }}.sorted { $0.2 > $1.2 }
            var used: Set<String> = []
            for (new, old, _) in pairs where mapping[new] == nil && !used.contains(old) {
                mapping[new] = old; used.insert(old)
            }
            for new in detected where mapping[new] == nil {
                if let best = pairs.first(where: { $0.0 == new }), previous.merged.contains(best.1) { mapping[new] = best.1 }
            }
        }
        for id in detected where mapping[id] == nil { mapping[id] = UUID().uuidString }
        let turns = raw.compactMap { turn in mapping[turn.voice].map { VoiceTurn(start: turn.start, end: turn.end, voice: $0) } }
        let active = turns.map(\.voice).uniqued()
        let voices = (active + (previous?.overrides.map(\.turn.voice) ?? [])).uniqued()
        var names = previous?.names.filter { voices.contains($0.key) } ?? [:]
        var available = (people.map { [""] + $0 } ?? []).filter { !names.values.contains($0) }
        for voice in active where names[voice] == nil && !(previous?.voices.contains(voice) ?? false) && !available.isEmpty {
            names[voice] = available.removeFirst()
        }
        let order = Dictionary(uniqueKeysWithValues: active.enumerated().map { ($1, $0) })
        let index = TurnIndex(turns)
        var assignments: [Int: String] = [:]
        for line in lines {
            assignments[line.id] = index.totals(line.start, line.end).max {
                $0.value == $1.value ? order[$0.key, default: .max] > order[$1.key, default: .max] : $0.value < $1.value
            }?.key
        }
        var carried: [Override] = []
        var claimed: Set<Int> = []
        for edit in previous?.overrides ?? [] {
            let line = sameVersion ? lines.first { $0.id == edit.line } : lines.filter {
                !claimed.contains($0.id) && edit.turn.overlap($0.start, $0.end) > 0
            }.max { edit.turn.overlap($0.start, $0.end) < edit.turn.overlap($1.start, $1.end) }
            if let line {
                assignments[line.id] = edit.turn.voice
                claimed.insert(line.id)
                carried.append(Override(line: line.id, turn: edit.turn))
            }
        }
        return Self(voices: voices, turns: turns, assignments: assignments, names: names,
                    confirmed: previous?.confirmed == true && active.allSatisfy { previous?.voices.contains($0) == true },
                    overrides: carried, merged: previous?.merged ?? [])
    }

    public mutating func name(_ voice: String, as name: String) {
        guard voices.contains(voice) else { return }
        if let other = voices.first(where: { $0 != voice && names[$0] == name }) { names[other] = names[voice] }
        names[voice] = name
    }

    public mutating func merge(_ source: String, into target: String) {
        guard source != target, voices.contains(source), voices.contains(target) else { return }
        func moved(_ turn: VoiceTurn) -> VoiceTurn {
            turn.voice == source ? VoiceTurn(start: turn.start, end: turn.end, voice: target) : turn
        }
        turns = turns.map(moved)
        overrides = overrides.map { Override(line: $0.line, turn: moved($0.turn)) }
        assignments = assignments.mapValues { $0 == source ? target : $0 }
        if names[target] == nil { names[target] = names[source] }
        names[source] = nil
        voices.removeAll { $0 == source }
        merged.remove(source)
        merged.insert(target)
    }

    public mutating func reassign(_ line: TranscriptSegment, to voice: String) {
        guard voices.contains(voice) else { return }
        assignments[line.id] = voice
        overrides.removeAll { $0.line == line.id }
        overrides.append(Override(line: line.id, turn: VoiceTurn(start: line.start, end: line.end, voice: voice)))
    }

    public func percent(_ voice: String) -> Int {
        let total = turns.reduce(0) { $0 + $1.end - $1.start }
        guard total > 0 else { return 0 }
        let time = turns.filter { $0.voice == voice }.reduce(0) { $0 + $1.end - $1.start }
        return Int((100 * time / total).rounded())
    }

    /// Subtract other voices rather than playing through overlap. Use at most five seconds.
    public func sample(_ voice: String) -> VoiceTurn? {
        var best: VoiceTurn?
        let others = turns.filter { $0.voice != voice }
        for turn in turns where turn.voice == voice {
            var start = turn.start
            for other in others where other.end > start && other.start < turn.end {
                if other.start > start { consider(start, other.start) }
                start = max(start, other.end)
            }
            consider(start, turn.end)
        }
        guard let selected = best else { return nil }
        return VoiceTurn(start: selected.start, end: min(selected.end, selected.start + 5), voice: voice)

        func consider(_ start: Double, _ end: Double) {
            if end - start > (best.map { $0.end - $0.start } ?? 0) {
                best = VoiceTurn(start: start, end: end, voice: voice)
            }
        }
    }

    public func quote(for sample: VoiceTurn, lines: [TranscriptSegment]) -> String? {
        lines.filter { sample.overlap($0.start, $0.end) > 0 }.max {
            sample.overlap($0.start, $0.end) < sample.overlap($1.start, $1.end)
        }?.text
    }
}

private struct TurnIndex {
    let turns: [VoiceTurn]
    let latestEnd: [Double]

    init(_ turns: [VoiceTurn]) {
        self.turns = turns
        var end = -Double.infinity
        latestEnd = turns.map { end = max(end, $0.end); return end }
    }

    func totals(_ start: Double, _ end: Double) -> [String: Double] {
        var low = 0, high = turns.count
        while low < high {
            let middle = (low + high) / 2
            if latestEnd[middle] <= start { low = middle + 1 } else { high = middle }
        }
        var totals: [String: Double] = [:]
        for turn in turns[low...] {
            if turn.start >= end { break }
            let seconds = turn.overlap(start, end)
            if seconds > 0 { totals[turn.voice, default: 0] += seconds }
        }
        return totals
    }
}

private extension Array where Element: Hashable {
    func uniqued() -> Self {
        var seen: Set<Element> = []
        return filter { seen.insert($0).inserted }
    }
}
