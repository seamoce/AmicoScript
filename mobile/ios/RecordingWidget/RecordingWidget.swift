import ActivityKit
import SwiftUI
import WidgetKit

@main
struct RecordingWidget: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: RecordingActivityAttributes.self) { context in
            let scheme: ColorScheme = context.state.isDark ? .dark : .light
            RecordingCard(recordingID: context.attributes.recordingID, state: context.state, isStale: context.isStale)
                .padding(.horizontal, 16)
                .padding(.vertical, 13)
                .environment(\.colorScheme, scheme)
                .activityBackgroundTint(Palette.canvas.resolved(in: scheme))
                .activitySystemActionForegroundColor(Palette.brand.resolved(in: scheme))
        } dynamicIsland: { context in
            let state = context.state
            let status = RecordingStatus(state: state, isStale: context.isStale)
            // The island is black in both appearances, so it always takes the dark palette.
            return DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    RecordingTimer(state: state, isStale: context.isStale, size: 24, alignment: .leading)
                        .padding(.leading, 6)
                        .environment(\.colorScheme, .dark)
                }
                DynamicIslandExpandedRegion(.trailing) {
                    RecorderMark().padding(.trailing, 6).environment(\.colorScheme, .dark)
                }
                DynamicIslandExpandedRegion(.bottom) {
                    VStack(spacing: 8) {
                        HStack(spacing: 12) {
                            status.label
                            Spacer(minLength: 0)
                            MeterStrip(levels: context.isStale ? [] : state.levels, tint: status.meterTint).frame(width: 150, height: 24)
                        }
                        if !context.isStale {
                            RecordingControls(recordingID: context.attributes.recordingID, canPause: status.isRecording)
                        }
                    }
                    .padding(.horizontal, 6)
                    .dynamicTypeSize(...DynamicTypeSize.xxLarge)
                    .environment(\.colorScheme, .dark)
                }
            } compactLeading: {
                status.glyph.environment(\.colorScheme, .dark)
            } compactTrailing: {
                if !context.isStale {
                    RecordingTimer(state: state, isStale: false, size: 14, alignment: .trailing)
                        .frame(maxWidth: 52, alignment: .trailing)
                        .environment(\.colorScheme, .dark)
                }
            } minimal: {
                status.glyph.environment(\.colorScheme, .dark)
            }
        }
    }
}

private extension Color {
    /// The system reads these tints outside the card's environment.
    func resolved(in scheme: ColorScheme) -> Color {
        Color(uiColor: UIColor(self).resolvedColor(with: UITraitCollection(userInterfaceStyle: scheme == .dark ? .dark : .light)))
    }
}

/// The recorder screen in small: stone ground, Plex Mono timer, cobalt waveform.
private struct RecordingCard: View {
    let recordingID: UUID
    let state: RecordingActivityAttributes.ContentState
    let isStale: Bool
    @Environment(\.dynamicTypeSize) private var textSize

    var body: some View {
        let status = RecordingStatus(state: state, isStale: isStale)
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 0) {
                status.label
                Spacer(minLength: 8)
                RecorderMark()
            }
            HStack(spacing: 12) {
                RecordingTimer(state: state, isStale: isStale, size: 40, alignment: .leading)
                    .frame(maxWidth: .infinity, alignment: .leading)
                if !textSize.isAccessibilitySize {
                    MeterStrip(levels: isStale ? [] : state.levels, tint: status.meterTint).frame(width: 170, height: 40)
                }
            }
            if !isStale { RecordingControls(recordingID: recordingID, canPause: status.isRecording) }
        }
        // iOS clips an activity taller than 160 pt, which would hide the controls.
        .dynamicTypeSize(...DynamicTypeSize.accessibility1)
    }
}

private struct RecorderMark: View {
    var body: some View {
        Image("RecorderMark").resizable().frame(width: 24, height: 24)
            .foregroundStyle(Palette.brand).accessibilityHidden(true)
    }
}

private struct RecordingControls: View {
    let recordingID: UUID
    let canPause: Bool

    var body: some View {
        HStack(spacing: 8) {
            if canPause {
                Button(intent: PauseRecordingIntent(recordingID: recordingID)) {
                    capsule("Pause", symbol: "pause.fill", ink: Palette.ink, fill: Palette.surfaceAlt)
                }
                .accessibilityLabel(Text("Pause recording"))
            } else {
                Button(intent: ResumeRecordingIntent(recordingID: recordingID)) {
                    capsule("Resume", symbol: "mic", ink: Palette.ink, fill: Palette.surfaceAlt)
                }
                .accessibilityLabel(Text("Resume recording"))
            }
            Button(intent: StopRecordingIntent(recordingID: recordingID)) {
                capsule("Done", symbol: "stop.fill", ink: .white, fill: Palette.brandFill)
            }
            .accessibilityLabel(Text("Stop and save recording"))
        }
        .buttonStyle(.plain)
    }

    private func capsule(_ title: LocalizedStringKey, symbol: String, ink: Color, fill: Color) -> some View {
        HStack(spacing: 8) {
            Image(systemName: symbol).font(.system(size: 15, weight: .semibold))
            Text(title).font(PlexType.sans(16, .bold)).lineLimit(1).minimumScaleFactor(0.7)
        }
        .foregroundStyle(ink)
        .padding(.horizontal, 10)
        .frame(maxWidth: .infinity, minHeight: 44)
        .background(fill, in: Capsule())
        .contentShape(Capsule())
    }
}

private struct RecordingStatus {
    let state: RecordingActivityAttributes.ContentState
    let isStale: Bool

    var isRecording: Bool { state.timerOrigin != nil && !isStale }
    var tint: Color { isStale ? Palette.inkMuted : isRecording ? Palette.danger : Palette.warning }
    var meterTint: Color { isRecording ? Palette.brand : Palette.mark }
    var symbol: String { isStale ? "mic.slash" : isRecording ? "mic" : "pause.fill" }
    var title: LocalizedStringKey { isStale ? "Open to check recording" : isRecording ? "Recording" : "Paused" }

    var label: some View {
        HStack(spacing: 7) {
            glyph.accessibilityHidden(true)
            Text(title).font(PlexType.sans(15, .medium, relativeTo: .subheadline)).foregroundStyle(tint)
                .lineLimit(1).minimumScaleFactor(0.7)
        }
    }

    var glyph: some View {
        Image(systemName: symbol)
            .font(.system(size: 15, weight: .semibold))
            .foregroundStyle(tint)
            .accessibilityLabel(Text(title))
    }
}

private struct RecordingTimer: View {
    let state: RecordingActivityAttributes.ContentState
    let isStale: Bool
    let size: CGFloat
    let alignment: TextAlignment

    private var time: Text {
        if let origin = state.timerOrigin, !isStale { return Text(origin, style: .timer) }
        return Text(Duration.seconds(state.elapsedSeconds),
                    format: .time(pattern: state.elapsedSeconds >= 3600 ? .hourMinuteSecond : .minuteSecond))
    }

    var body: some View {
        time.font(.custom("IBMPlexMono-Medium", fixedSize: size))
            .tracking(size * -0.03)
            .foregroundStyle(Palette.ink)
            .lineLimit(1)
            .minimumScaleFactor(0.6)
            .multilineTextAlignment(alignment)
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
            let width = min(4, stride / 2)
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
