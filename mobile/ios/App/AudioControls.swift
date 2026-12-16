import AVFoundation
import Foundation
import Observation
import UIKit

@MainActor
final class MicrophoneCapture: NSObject, AVAudioRecorderDelegate {
    private var recorder: AVAudioRecorder?
    /// Recorded length at the moment of pausing; nil while capturing.
    private var pausedAt: Double?
    private var interruptionObserver: (any NSObjectProtocol)?
    private var completion: (@MainActor (String?) -> Void)?

    func start(at url: URL, completion: @escaping @MainActor (String?) -> Void) throws {
        let session = AVAudioSession.sharedInstance()
        try session.setCategory(.record, mode: .default)
        try session.setActive(true)
        do {
            let recorder = try AVAudioRecorder(url: url, settings: [
                AVFormatIDKey: kAudioFormatMPEG4AAC, AVSampleRateKey: 44_100,
                AVNumberOfChannelsKey: 1, AVEncoderBitRateKey: 64_000,
            ])
            recorder.delegate = self
            guard recorder.record() else { throw CaptureError.cannotStart }
            recorder.isMeteringEnabled = true
            self.completion = completion
            self.recorder = recorder
            let captureID = ObjectIdentifier(recorder)
            interruptionObserver = NotificationCenter.default.addObserver(
                forName: AVAudioSession.interruptionNotification, object: session, queue: .main
            ) { [weak self] note in
                guard note.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt == AVAudioSession.InterruptionType.began.rawValue else { return }
                Task { @MainActor [weak self] in
                    guard let self, self.recorder.map(ObjectIdentifier.init) == captureID else { return }
                    // A paused capture has nothing to lose: keep it open and reactivate the session on resume.
                    guard self.pausedAt == nil else { return }
                    self.stop(notice: "Recording was interrupted by iOS.")
                }
            }
        } catch {
            try? session.setActive(false, options: .notifyOthersOnDeactivation)
            throw error
        }
    }

    /// Tells the hand that the microphone is on. iOS mutes haptics while recording, so they
    /// are allowed only for this moment: otherwise alert sounds would end up in the audio.
    func confirmStart() {
        let session = AVAudioSession.sharedInstance()
        guard (try? session.setAllowHapticsAndSystemSoundsDuringRecording(true)) != nil else { return }
        UINotificationFeedbackGenerator().notificationOccurred(.success)
        Task {
            try? await Task.sleep(for: .milliseconds(600))
            try? session.setAllowHapticsAndSystemSoundsDuringRecording(false)
        }
    }

    /// Recorded time, without pauses.
    var elapsed: Double { pausedAt ?? recorder?.currentTime ?? 0 }

    func pause() {
        guard let recorder, pausedAt == nil else { return }
        pausedAt = recorder.currentTime
        recorder.pause()
    }

    func resume() throws {
        guard let recorder, pausedAt != nil else { return }
        try AVAudioSession.sharedInstance().setActive(true)
        guard recorder.record() else { throw CaptureError.cannotStart }
        pausedAt = nil
    }

    func peakPower() -> Float? {
        guard let recorder, recorder.isRecording else { return nil }
        recorder.updateMeters()
        return recorder.peakPower(forChannel: 0)
    }

    func stop(notice: String? = nil) {
        guard let recorder else { return }
        recorder.stop() // Synchronously closes and finalizes the audio file.
        finish(ObjectIdentifier(recorder), notice: notice)
    }

    nonisolated func audioRecorderDidFinishRecording(_ recorder: AVAudioRecorder, successfully flag: Bool) {
        let id = ObjectIdentifier(recorder)
        Task { @MainActor [weak self] in
            self?.finish(id, notice: flag ? nil : "iOS could not finish recording normally.")
        }
    }

    nonisolated func audioRecorderEncodeErrorDidOccur(_ recorder: AVAudioRecorder, error: (any Error)?) {
        let id = ObjectIdentifier(recorder)
        let notice = error?.localizedDescription ?? "The microphone recording stopped with an encoding error."
        Task { @MainActor [weak self] in
            guard let self, self.recorder.map(ObjectIdentifier.init) == id else { return }
            self.stop(notice: notice)
        }
    }

    private func finish(_ id: ObjectIdentifier, notice: String?) {
        guard recorder.map(ObjectIdentifier.init) == id else { return }
        recorder = nil
        pausedAt = nil
        if let interruptionObserver { NotificationCenter.default.removeObserver(interruptionObserver) }
        interruptionObserver = nil
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        let handler = completion
        completion = nil
        handler?(notice)
    }

    enum CaptureError: LocalizedError {
        case cannotStart, permissionDenied

        var errorDescription: String? {
            switch self {
            case .cannotStart: "The microphone could not start recording."
            case .permissionDenied: "Allow microphone access in Settings → AmicoScript to record. You can still import files."
            }
        }
    }
}

@MainActor @Observable
final class RecordingPlayback {
    private(set) var position = 0.0
    private(set) var isPlaying = false
    private(set) var rate: Float = 1
    @ObservationIgnored private var url: URL?
    @ObservationIgnored private var player: AVAudioPlayer?
    @ObservationIgnored private var ticker: Task<Void, Never>?

    func select(_ url: URL?) {
        guard self.url != url else { return }
        pause()
        self.url = url
        player = nil
        position = 0
    }

    func play(from timestamp: Double? = nil, through end: Double? = nil) throws {
        guard let url else { return }
        let player = try self.player ?? AVAudioPlayer(contentsOf: url)
        self.player = player
        player.enableRate = true
        player.rate = rate
        let requested = timestamp ?? position
        seek(to: requested < player.duration ? requested : 0)
        let session = AVAudioSession.sharedInstance()
        try session.setCategory(.playback, mode: .spokenAudio)
        try session.setActive(true)
        guard player.play() else {
            try? session.setActive(false, options: .notifyOthersOnDeactivation)
            throw PlaybackError.cannotPlay
        }
        isPlaying = true
        ticker?.cancel()
        ticker = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(for: .milliseconds(end == nil ? 160 : 60))
                guard !Task.isCancelled, let self, let player = self.player else { return }
                if !player.isPlaying || (end.map { player.currentTime >= $0 } ?? false) {
                    self.pause()
                    self.seek(to: end ?? player.duration)
                    return
                }
                self.position = player.currentTime
            }
        }
    }

    func setRate(_ rate: Float) {
        guard [Float(1), 1.25, 1.5, 2].contains(rate) else { return }
        self.rate = rate
        player?.rate = rate
    }

    func skip(_ seconds: Double) { seek(to: (player?.currentTime ?? position) + seconds) }

    func seek(to seconds: Double) {
        guard seconds.isFinite else { return }
        position = max(0, min(seconds, player?.duration ?? seconds))
        player?.currentTime = position
    }

    func pause() {
        ticker?.cancel()
        ticker = nil
        guard isPlaying else { return }
        position = player?.currentTime ?? position
        player?.pause()
        isPlaying = false
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }

    private enum PlaybackError: LocalizedError {
        case cannotPlay
        var errorDescription: String? { "The local recording could not be played." }
    }
}
