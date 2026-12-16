import ActivityKit
import SwiftUI
import WidgetKit

@main
struct RecordingWidget: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: RecordingActivityAttributes.self) { context in
            RecordingIndicator(recordingID: context.attributes.recordingID, state: context.state, isStale: context.isStale)
                .padding(.horizontal, 18)
                .padding(.vertical, 14)
                .activityBackgroundTint(Color(red: 0.07, green: 0.16, blue: 0.31))
                .activitySystemActionForegroundColor(.white)
        } dynamicIsland: { context in
            let state = context.state
            let status = RecordingStatus(state: state, isStale: context.isStale)
            return DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    status.glyph.padding(.leading, 6)
                }
                DynamicIslandExpandedRegion(.trailing) {
                    RecordingTimer(state: state, isStale: context.isStale)
                        .frame(maxWidth: 80, alignment: .trailing)
                        .padding(.trailing, 6)
                }
                DynamicIslandExpandedRegion(.bottom) {
                    VStack(alignment: .leading, spacing: 6) {
                        Text(status.title).font(.subheadline.weight(.semibold))
                        MeterStrip(levels: context.isStale ? [] : state.levels, tint: status.meterTint)
                            .frame(height: 20)
                    }
                    .padding(.horizontal, 6)
                }
            } compactLeading: {
                status.glyph
            } compactTrailing: {
                if !context.isStale {
                    RecordingTimer(state: state, isStale: false)
                        .font(.caption2.weight(.semibold))
                        .frame(maxWidth: 48, alignment: .trailing)
                }
            } minimal: {
                status.glyph
            }
        }
    }
}

private struct RecordingIndicator: View {
    let recordingID: UUID
    let state: RecordingActivityAttributes.ContentState
    let isStale: Bool
    @Environment(\.dynamicTypeSize) private var textSize
    @ScaledMetric(relativeTo: .title2) private var timerWidth = 94.0

    var body: some View {
        let status = RecordingStatus(state: state, isStale: isStale)
        let layout = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8))
                                                  : AnyLayout(HStackLayout(spacing: 10))
        VStack(alignment: .leading, spacing: 8) {
            layout {
                HStack(alignment: .firstTextBaseline, spacing: 9) {
                    status.glyph.accessibilityHidden(true)
                    VStack(alignment: .leading, spacing: 2) {
                        Text("AmicoScript").font(.caption2.weight(.medium)).foregroundStyle(RecordingStatus.cobalt)
                        Text(status.title).font(.subheadline.weight(.semibold)).foregroundStyle(.white)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                RecordingTimer(state: state, isStale: isStale)
                    .font(.title2.weight(.semibold))
                    .frame(width: timerWidth, alignment: textSize.isAccessibilitySize ? .leading : .trailing)
            }
            MeterStrip(levels: isStale ? [] : state.levels, tint: status.meterTint).frame(height: 24)
            if !isStale {
                RecordingControls(recordingID: recordingID, canPause: status.isRecording)
            }
        }
    }
}

private struct RecordingControls: View {
    let recordingID: UUID
    let canPause: Bool
    @Environment(\.dynamicTypeSize) private var textSize

    var body: some View {
        let layout = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 8)) : AnyLayout(HStackLayout(spacing: 8))
        layout {
            if canPause {
                Button(intent: PauseRecordingIntent(recordingID: recordingID)) {
                    capsule("Pause", symbol: "pause.fill", fill: .white.opacity(0.13))
                }
                .accessibilityLabel(Text("Pause recording"))
            } else {
                Button(intent: ResumeRecordingIntent(recordingID: recordingID)) {
                    capsule("Resume", symbol: "mic.fill", fill: .white.opacity(0.13))
                }
                .accessibilityLabel(Text("Resume recording"))
            }
            Button(intent: StopRecordingIntent(recordingID: recordingID)) {
                capsule("Stop and save", symbol: "stop.fill", fill: Color(red: 0.16, green: 0.38, blue: 0.77))
            }
            .accessibilityLabel(Text("Stop and save recording"))
        }
        .buttonStyle(.plain)
    }

    private func capsule(_ title: LocalizedStringKey, symbol: String, fill: Color) -> some View {
        Label(title, systemImage: symbol)
            .font(.callout.weight(.semibold))
            .multilineTextAlignment(.center)
            .foregroundStyle(.white)
            .padding(.horizontal, 10)
            .padding(.vertical, 8)
            .frame(maxWidth: .infinity, minHeight: 44)
            .background(fill, in: Capsule())
            .contentShape(Capsule())
    }
}

private struct RecordingStatus {
    let state: RecordingActivityAttributes.ContentState
    let isStale: Bool

    static let cobalt = Color(red: 0.55, green: 0.69, blue: 0.95)
    var isRecording: Bool { state.timerOrigin != nil && !isStale }
    var tint: Color { isStale ? Self.cobalt : isRecording ? Color(red: 1, green: 0.60, blue: 0.55) : Color(red: 0.91, green: 0.73, blue: 0.44) }
    var meterTint: Color { isRecording ? Self.cobalt : .white.opacity(0.42) }
    var symbol: String { isStale ? "mic.slash" : isRecording ? "mic.fill" : "pause.fill" }
    var title: LocalizedStringKey { isStale ? "Open to check recording" : isRecording ? "Recording in progress" : "Recording paused" }

    var glyph: some View {
        Image(systemName: symbol)
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(tint)
            .accessibilityLabel(Text(title))
    }
}

private struct RecordingTimer: View {
    let state: RecordingActivityAttributes.ContentState
    let isStale: Bool

    private var time: Text {
        if let origin = state.timerOrigin, !isStale { return Text(origin, style: .timer) }
        return Text(Duration.seconds(state.elapsedSeconds),
                    format: .time(pattern: state.elapsedSeconds >= 3600 ? .hourMinuteSecond : .minuteSecond))
    }

    var body: some View {
        time.monospacedDigit()
            .foregroundStyle(.white)
            .lineLimit(1)
            .minimumScaleFactor(0.65)
            .multilineTextAlignment(.trailing)
            .accessibilityLabel(Text("Elapsed time: \(time)"))
    }
}

private struct MeterStrip: View {
    let levels: [UInt8]
    let tint: Color

    var body: some View {
        Canvas { context, size in
            let slots = 20
            let stride = size.width / Double(slots)
            let width = min(3, stride / 2)
            let recent = levels.suffix(slots)
            for i in 0..<slots {
                let offset = i - (slots - recent.count)
                let height = offset < 0 ? 2 : max(2, Double(recent[recent.startIndex + offset]) / 255 * size.height)
                let rect = CGRect(x: (Double(i) + 0.5) * stride - width / 2, y: (size.height - height) / 2,
                                  width: width, height: height)
                context.fill(Path(roundedRect: rect, cornerRadius: width / 2), with: .color(offset < 0 ? tint.opacity(0.4) : tint))
            }
        }
        .accessibilityHidden(true)
    }
}
