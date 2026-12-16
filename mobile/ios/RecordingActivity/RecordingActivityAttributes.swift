import ActivityKit
import Foundation

/// The Lock Screen gets only timing and quantized levels, never audio or a clip title.
struct RecordingActivityAttributes: ActivityAttributes {
    let recordingID: UUID

    struct ContentState: Codable, Hashable {
        /// The timer's origin while recording; nil freezes the last measured duration.
        var timerOrigin: Date?
        var elapsedSeconds: Int
        var levels: [UInt8]
    }
}
