import AmicoCore
import SwiftUI

private struct WaveformRequest: Hashable, Sendable {
    let url: URL
    let seconds: ClosedRange<Double>
}

private actor PlaybackPeakCache {
    static let shared = PlaybackPeakCache()

    private final class Peaks {
        let values: [Float]
        init(_ values: [Float]) { self.values = values }
    }

    // Files in the library are immutable. Keep this cache in memory so no derived audio data is written to disk.
    private let cache: NSCache<NSString, Peaks> = {
        let cache = NSCache<NSString, Peaks>()
        cache.countLimit = 32
        return cache
    }()

    func peaks(for request: WaveformRequest) throws -> [Float] {
        try Task.checkCancellation()
        let key = "\(request.url.absoluteString)|\(request.seconds.lowerBound)|\(request.seconds.upperBound)" as NSString
        if let hit = cache.object(forKey: key) { return hit.values }
        let values = try LocalAudio.waveformPeaks(at: request.url, seconds: request.seconds)
        cache.setObject(Peaks(values), forKey: key)
        return values
    }
}

/// The waveform and its scrubber share one time range. Until real peaks are
/// available, the same control presents a plain playback track.
struct PlaybackWaveform: View {
    let url: URL?
    let seconds: ClosedRange<Double>
    let position: Double
    let seek: (Double) -> Void

    @State private var response: (request: WaveformRequest, values: [Float])?
    @State private var failedRequest: WaveformRequest?

    private var request: WaveformRequest? { url.map { WaveformRequest(url: $0, seconds: seconds) } }
    private var peaks: [Float] { response?.request == request ? response?.values ?? [] : [] }
    private var span: Double { seconds.upperBound - seconds.lowerBound }
    private var progress: Double { span > 0 ? min(1, max(0, (position - seconds.lowerBound) / span)) : 0 }

    var body: some View {
        Canvas { context, size in
            let peaks = peaks
            let x = size.width * progress
            if peaks.isEmpty {
                let rail = CGRect(x: 0, y: size.height / 2 - 1, width: size.width, height: 2)
                context.fill(Path(rail), with: .color(.white.opacity(0.35)))
                context.fill(Path(CGRect(x: 0, y: rail.minY, width: x, height: rail.height)), with: .color(.white))
            } else {
                drawPeaks(peaks, context, in: size, playedWidth: x)
            }
            // Clamp the marker inward so the very start and end stay visible.
            let markerX = max(0, min(size.width - 2, x - 1))
            let marker = CGRect(x: markerX, y: 1, width: min(2, size.width), height: max(0, size.height - 2))
            context.fill(Path(roundedRect: marker, cornerRadius: 1), with: .color(.white.opacity(0.85)))
        }
        .overlay(alignment: .bottomTrailing) {
            if let request, failedRequest == request {
                Image(systemName: "waveform.slash").font(.caption).foregroundStyle(Palette.onAudioFieldMuted)
                    .accessibilityHidden(true)
            }
        }
        .overlay {
            GeometryReader { proxy in
                Color.clear.contentShape(Rectangle())
                    .gesture(DragGesture(minimumDistance: 0).onChanged { value in
                        guard proxy.size.width > 0, span > 0 else { return }
                        seek(seconds.lowerBound + span * min(1, max(0, value.location.x / proxy.size.width)))
                    })
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(ui("Position"))
        .accessibilityValue(spokenTime(max(seconds.lowerBound, min(seconds.upperBound, position))))
        .accessibilityAdjustableAction { direction in
            let delta = span > 15 ? 5.0 : 1.0
            switch direction {
            case .increment: seek(min(seconds.upperBound, position + delta))
            case .decrement: seek(max(seconds.lowerBound, position - delta))
            @unknown default: break
            }
        }
        .task(id: request) {
            guard let request, span > 0 else { return }
            do {
                let loaded = try await PlaybackPeakCache.shared.peaks(for: request)
                if !Task.isCancelled { response = (request, loaded); failedRequest = nil }
            } catch where !Task.isCancelled { failedRequest = request }
            catch { /* The reader moved to a different file or closed. */ }
        }
    }

    private func drawPeaks(_ peaks: [Float], _ context: GraphicsContext, in size: CGSize, playedWidth: CGFloat) {
        let slots = max(1, min(peaks.count, Int(size.width / 6)))
        let step = size.width / CGFloat(slots)
        let barWidth = min(3, step / 2)
        let scale = max(0.04, peaks.max() ?? 1)
        for slot in 0..<slots {
            let start = slot * peaks.count / slots
            let end = (slot + 1) * peaks.count / slots
            let peak = peaks[start..<end].max() ?? 0
            let height = max(3, (size.height - 8) * CGFloat(peak / scale).squareRoot())
            let center = (CGFloat(slot) + 0.5) * step
            let rect = CGRect(x: center - barWidth / 2, y: (size.height - height) / 2, width: barWidth, height: height)
            context.fill(Path(roundedRect: rect, cornerRadius: barWidth / 2),
                         with: .color(.white.opacity(center <= playedWidth ? 1 : 0.38)))
        }
    }
}

struct FieldPlayButton: View {
    let isPlaying: Bool
    var diameter: CGFloat = 56
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: isPlaying ? "pause.fill" : "play.fill")
                .font(.system(size: diameter * 0.38, weight: .semibold)).foregroundStyle(Palette.brandFill)
                .frame(width: diameter, height: diameter).background(.white, in: Circle())
        }.buttonStyle(NotebookPress()).accessibilityLabel(ui(isPlaying ? "Pause" : "Play"))
    }
}
