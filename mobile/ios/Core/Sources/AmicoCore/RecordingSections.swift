import Foundation

public enum RecordingPeriod: Hashable, Sendable {
    case today, yesterday
    /// The first instant of the month.
    case month(Date)
    /// Recordings saved before dates were stored.
    case undated
}

public struct RecordingSection: Identifiable, Sendable {
    public var id: RecordingPeriod { period }
    public let period: RecordingPeriod
    public let recordings: [LibraryRecording]
}

extension RecordingSection {
    /// Newest first. Recordings with the same date, or with none, keep the order they came in.
    public static func group(_ recordings: [LibraryRecording], now: Date = .now, calendar: Calendar = .current) -> [RecordingSection] {
        let ordered = recordings.enumerated().sorted { a, b in
            let (first, second) = (a.element.clip.createdAt ?? .distantPast, b.element.clip.createdAt ?? .distantPast)
            return first == second ? a.offset < b.offset : first > second
        }.map(\.element)
        var periods: [RecordingPeriod] = []
        var members: [RecordingPeriod: [LibraryRecording]] = [:]
        for recording in ordered {
            let period = period(of: recording.clip.createdAt, now: now, calendar: calendar)
            if members[period] == nil { periods.append(period) }
            members[period, default: []].append(recording)
        }
        return periods.map { RecordingSection(period: $0, recordings: members[$0] ?? []) }
    }

    private static func period(of date: Date?, now: Date, calendar: Calendar) -> RecordingPeriod {
        guard let date else { return .undated }
        if calendar.isDate(date, inSameDayAs: now) { return .today }
        if let yesterday = calendar.date(byAdding: .day, value: -1, to: now), calendar.isDate(date, inSameDayAs: yesterday) { return .yesterday }
        return .month(calendar.dateInterval(of: .month, for: date)?.start ?? date)
    }
}
