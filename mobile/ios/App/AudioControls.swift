import AVFoundation
import Foundation
import Observation
import UIKit

/// Map measured dBFS to display amplitude, suppressing the ordinary room noise floor.
func recordingAmplitude(_ decibels: Float) -> Float {
    guard decibels.isFinite else { return 0 }
    let level = min(1, max(0, (decibels + 55) / 49))
    return level * level
}

@MainActor
final class MicrophoneCapture: NSObject, AVAudioRecorderDelegate {
    private var recorder: AVAudioRecorder?
    private var directory: URL?
    private var nextPart = 0
    private var finishedSeconds = 0.0
    private var lastElapsed = 0.0
    private var incompletePart = false
    private var meterTask: Task<Void, Never>?
    private var interruptionObserver: (any NSObjectProtocol)?
    private var onSample: (@MainActor (Double, Float) -> Void)?
    private var completion: (@MainActor (String?) -> Void)?

    func start(in directory: URL, resumeAt elapsed: Double = 0, onInterruption: @escaping @MainActor () -> Void,
               onSample: (@MainActor (Double, Float) -> Void)? = nil,
               completion: @escaping @MainActor (String?) -> Void) throws {
        let session = AVAudioSession.sharedInstance()
        try session.setCategory(.record, mode: .default)
        // Never reuse a part number after recovery, even if its tail could not be decoded.
        let existing = try FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)
            .filter { $0.pathExtension == "m4a" }.compactMap { Int($0.deletingPathExtension().lastPathComponent) }
        nextPart = (existing.max() ?? -1) + 1
        try startPart(in: directory)
        finishedSeconds = elapsed
        lastElapsed = elapsed
        self.directory = directory
        self.completion = completion
        self.onSample = onSample
        interruptionObserver = NotificationCenter.default.addObserver(
            forName: AVAudioSession.interruptionNotification, object: session, queue: .main
        ) { [weak self] note in
            guard note.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt == AVAudioSession.InterruptionType.began.rawValue else { return }
            // Delivery is on OperationQueue.main. Transition before iOS can suspend the app.
            MainActor.assumeIsolated {
                guard let self, self.directory == directory, self.recorder != nil else { return }
                self.pause()
                onInterruption()
            }
        }
    }

    private func startPart(in directory: URL) throws {
        let session = AVAudioSession.sharedInstance()
        try session.setActive(true)
        let url = directory.appending(path: "\(nextPart).m4a")
        do {
            let recorder = try AVAudioRecorder(url: url, settings: [
                AVFormatIDKey: kAudioFormatMPEG4AAC, AVSampleRateKey: 44_100,
                AVNumberOfChannelsKey: 1, AVEncoderBitRateKey: 64_000,
            ])
            recorder.delegate = self
            guard recorder.record() else { throw CaptureError.cannotStart }
            recorder.isMeteringEnabled = true
            self.recorder = recorder
            nextPart += 1
            startMeter()
        } catch {
            try? FileManager.default.removeItem(at: url)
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

    /// currentTime is only valid while capturing; finished parts supply the paused duration.
    var elapsed: Double {
        if let recorder, recorder.isRecording { lastElapsed = max(lastElapsed, finishedSeconds + recorder.currentTime) }
        return lastElapsed
    }

    func pause() { closePart() }

    func resume() throws {
        guard let directory, recorder == nil else { return }
        // Never restart a recorder that iOS interrupted: it can replace the existing AAC.
        try startPart(in: directory)
    }

    private func closePart() {
        guard let recorder else { return }
        self.recorder = nil // Ignore the delegate callback for this part's intentional stop.
        meterTask?.cancel()
        meterTask = nil
        recorder.stop()
        if let file = try? AVAudioFile(forReading: recorder.url), file.length > 0 {
            finishedSeconds += Double(file.length) / file.fileFormat.sampleRate
        } else { incompletePart = true }
        lastElapsed = finishedSeconds
    }

    private func startMeter() {
        meterTask = Task { [weak self] in
            while !Task.isCancelled {
                guard let self else { return }
                let elapsed = self.elapsed
                if let onSample = self.onSample, let peak = self.peakPower() { onSample(elapsed, peak) }
                // Sample even if the UI isn't visible, but do not sample at display refresh rate.
                try? await Task.sleep(for: .milliseconds(250))
            }
        }
    }

    func peakPower() -> Float? {
        guard let recorder, recorder.isRecording else { return nil }
        recorder.updateMeters()
        return recorder.peakPower(forChannel: 0)
    }

    func stop(notice: String? = nil) {
        guard directory != nil else { return }
        closePart()
        directory = nil
        nextPart = 0
        finishedSeconds = 0
        lastElapsed = 0
        onSample = nil
        if let interruptionObserver { NotificationCenter.default.removeObserver(interruptionObserver) }
        interruptionObserver = nil
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        let handler = completion
        let hadIncompletePart = incompletePart
        completion = nil
        incompletePart = false
        handler?(notice ?? (hadIncompletePart ? ui("An unreadable part was skipped. The playable audio was kept.") : nil))
    }

    nonisolated func audioRecorderDidFinishRecording(_ recorder: AVAudioRecorder, successfully flag: Bool) {
        let id = ObjectIdentifier(recorder)
        Task { @MainActor [weak self] in
            guard let self, self.recorder.map(ObjectIdentifier.init) == id else { return }
            self.stop(notice: flag ? nil : "iOS could not finish recording normally.")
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
