import ActivityKit
import UIKit

@MainActor
final class RecordingLiveActivity {
    private typealias Attributes = RecordingActivityAttributes
    private typealias Content = ActivityContent<Attributes.ContentState>

    private enum Update: Sendable {
        case content(Content, CheckedContinuation<Void, Never>?)
        case end

        func complete() {
            if case let .content(_, completion) = self { completion?.resume() }
        }
    }

    private var updates: AsyncStream<Update>.Continuation?
    private var levels: [UInt8] = []
    private var lastPublication = ContinuousClock.now
    private var isDark = false

    // Only on process launch. Rebuilding the SwiftUI root must not clear a current activity.
    private static let endOrphans: Void = {
        let leftovers = Activity<Attributes>.activities
        Task { for activity in leftovers { await activity.end(nil, dismissalPolicy: .immediate) } }
    }()

    init() { _ = Self.endOrphans }

    func start(recordingID: UUID, elapsed: Double) {
        guard updates == nil, ActivityAuthorizationInfo().areActivitiesEnabled else { return }
        levels.removeAll(keepingCapacity: true)
        lastPublication = .now
        guard let activity = try? Activity.request(attributes: Attributes(recordingID: recordingID),
                                                   content: snapshot(elapsed, paused: false)) else { return }
        let stream = AsyncStream<Update>.makeStream(bufferingPolicy: .bufferingNewest(1))
        updates = stream.continuation
        Self.deliver(activity, from: stream.stream)
    }

    func sample(elapsed: Double, peak: Float) {
        guard updates != nil else { return }
        if levels.count == 20 { levels.removeFirst() }
        levels.append(UInt8((255 * recordingAmplitude(peak)).rounded()))
        // ActivityKit draws a recent waveform snapshot, not a live meter at audio refresh rate.
        guard lastPublication.duration(to: .now) >= .seconds(8) else { return }
        publish(elapsed, paused: false)
    }

    func pause(elapsed: Double, whenPublished completion: CheckedContinuation<Void, Never>? = nil) {
        publish(elapsed, paused: true, whenPublished: completion)
    }

    func resume(elapsed: Double) {
        levels.removeAll(keepingCapacity: true)
        publish(elapsed, paused: false)
    }

    func end() {
        enqueue(.end)
        updates?.finish()
        updates = nil
        levels.removeAll(keepingCapacity: true)
    }

    private func publish(_ elapsed: Double, paused: Bool, whenPublished completion: CheckedContinuation<Void, Never>? = nil) {
        lastPublication = .now
        enqueue(.content(snapshot(elapsed, paused: paused), completion))
    }

    private func enqueue(_ update: Update) {
        switch updates?.yield(update) {
        case .enqueued: break
        case let .dropped(previous): previous.complete()
        case .terminated, nil: update.complete()
        @unknown default: update.complete()
        }
    }

    // ActivityKit's handle isn't Sendable. Give it to one worker, which serializes
    // pause, resume and dismissal and drops queued snapshots superseded by newer state.
    private nonisolated static func deliver(_ activity: sending Activity<Attributes>, from stream: AsyncStream<Update>) {
        Task {
            for await update in stream {
                switch update {
                case let .content(content, _):
                    if activity.activityState != .dismissed, activity.activityState != .ended {
                        await activity.update(content)
                    }
                    update.complete()
                case .end:
                    await activity.end(nil, dismissalPolicy: .immediate)
                    return
                }
            }
        }
    }

    private func refreshAppearance() {
        switch UserDefaults.standard.string(forKey: "notebookAppearance").flatMap(NotebookAppearance.init) ?? .system {
        case .light: isDark = false
        case .dark: isDark = true
        case .system:
            // In the background iOS flips the scene's style to take app switcher snapshots; keep the last one seen.
            let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
            if let scene = scenes.first(where: { $0.activationState == .foregroundActive }) {
                isDark = scene.traitCollection.userInterfaceStyle == .dark
            }
        }
    }

    private func snapshot(_ elapsed: Double, paused: Bool) -> Content {
        let now = Date.now
        refreshAppearance()
        let state = Attributes.ContentState(timerOrigin: paused ? nil : now.addingTimeInterval(-elapsed),
                                            elapsedSeconds: Int(elapsed), levels: levels, isDark: isDark)
        // A killed or suspended app cannot update the activity. Don't show an advancing
        // timer indefinitely if the recorder has stopped reporting.
        return Content(state: state, staleDate: now.addingTimeInterval(paused ? 15 * 60 : 45))
    }
}
