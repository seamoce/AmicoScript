import SwiftUI

struct RecordingWaveform: View {
    let isMeasuring: Bool
    var isPaused = false
    let readPeak: @MainActor () -> Float?

    @Environment(\.scenePhase) private var scenePhase
    @State private var history: [CGFloat] = []

    private static let barCount = 45
    private static let historyCapacity = 29

    var body: some View {
        Canvas { context, size in
            let slotWidth = size.width / CGFloat(Self.barCount)
            let barWidth = min(3, slotWidth / 2)
            // Right-align measured history against a fixed edge. The other
            // slots are neutral until there is actual input to draw.
            let firstSample = Self.historyCapacity - history.count
            for slot in 0..<Self.barCount {
                let index = slot - firstSample
                let measured = history.indices.contains(index)
                let height = max(3, size.height * (measured ? history[index] : 0))
                let frame = CGRect(x: (CGFloat(slot) + 0.5) * slotWidth - barWidth / 2,
                                   y: (size.height - height) / 2, width: barWidth, height: height)
                context.fill(Path(roundedRect: frame, cornerRadius: barWidth / 2),
                             with: .color(measured && !isPaused ? Palette.brand : Palette.mark))
            }
        }
        .accessibilityHidden(true)
        .task(id: isMeasuring && !isPaused && scenePhase == .active) {
            guard isMeasuring, !isPaused, scenePhase == .active else { return }
            history.removeAll(keepingCapacity: true)
            while !Task.isCancelled {
                if let peak = readPeak() {
                    if history.count == Self.historyCapacity { history.removeFirst() }
                    history.append(CGFloat(recordingAmplitude(peak)))
                }
                try? await Task.sleep(for: .milliseconds(70))
            }
        }
    }
}
