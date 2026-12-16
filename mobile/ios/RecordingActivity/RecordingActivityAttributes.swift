import ActivityKit
import Foundation

/// The Lock Screen gets only timing, quantized levels and the appearance, never audio or a clip title.
struct RecordingActivityAttributes: ActivityAttributes {
    let recordingID: UUID

    struct ContentState: Codable, Hashable {
        /// The timer's origin while recording; nil freezes the last measured duration.
        var timerOrigin: Date?
        var elapsedSeconds: Int
        var levels: [UInt8]
        /// The Lock Screen reports a dark scheme even when the iPhone is light, so the app says which palette to use.
        var isDark: Bool
    }
}
