import AmicoCore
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
    @ObservationIgnored private var source: PlaybackSource?
    @ObservationIgnored private var preparation: Task<Void, Never>?
    @ObservationIgnored private var ticker: Task<Void, Never>?

    func select(_ url: URL?) {
        guard self.url != url else { return }
        close()
        self.url = url
        position = 0
        SessionDiagnostics.shared.record(.selectionChanged)
    }

    func close() {
        pause()
        player = nil
        source = nil
    }

    func play(from timestamp: Double? = nil, through end: Double? = nil, onError: @escaping (any Error) -> Void) {
        let log = SessionDiagnostics.shared
        guard let url else { log.record(.playFailed); return }
        let requested = timestamp ?? position
        log.record(.playRequested(format: .init(rawValue: url.pathExtension.lowercased()) ?? .other,
                                  target: requested, resume: timestamp == nil, reusedPlayer: player != nil))
        if let player {
            do { try start(player, at: requested, through: end) }
            catch { log.record(.playFailed); onError(error) }
            return
        }
        // While decoding, the pause button cancels the pending start. Waveform seeks
        // and subsequent row taps update the target without decoding a second time.
        position = requested
        guard preparation == nil else { return }
        isPlaying = true
        preparation = Task { [weak self] in
            do {
                let source = try await PlaybackSource.prepare(url)
                guard !Task.isCancelled, let self else { return }
                self.preparation = nil
                let player = try AVAudioPlayer(contentsOf: source.url)
                self.source = source
                self.player = player
                try self.start(player, at: self.position, through: end)
            } catch {
                guard !Task.isCancelled, let self else { return }
                self.preparation = nil
                self.isPlaying = false
                log.record(.playFailed)
                onError(error)
            }
        }
    }

    private func start(_ player: AVAudioPlayer, at requested: Double, through end: Double?) throws {
        let log = SessionDiagnostics.shared
        player.enableRate = true
        player.rate = rate
        let duration = player.duration
        seek(to: requested < duration ? requested : 0)
        let session = AVAudioSession.sharedInstance()
        try session.setCategory(.playback, mode: .spokenAudio)
        try session.setActive(true)
        guard player.play() else {
            try? session.setActive(false, options: .notifyOthersOnDeactivation)
            throw PlaybackError.cannotPlay
        }
        log.record(.playStarted(duration: duration, applied: position, playerTime: player.currentTime))
        isPlaying = true
        ticker?.cancel()
        ticker = Task { [weak self] in
            var firstSample = true
            while !Task.isCancelled {
                try? await Task.sleep(for: .milliseconds(end == nil ? 160 : 60))
                guard !Task.isCancelled, let self, let player = self.player else { return }
                let time = player.currentTime
                let playing = player.isPlaying
                // Capture a seek that bounced back to zero, not every timer tick.
                if firstSample || !playing || time < self.position - 0.1 {
                    log.record(.playbackSample(playerTime: time, playing: playing))
                    firstSample = false
                }
                if !playing || (end.map { time >= $0 } ?? false) {
                    self.pause()
                    self.seek(to: end ?? player.duration)
                    return
                }
                self.position = time
            }
        }
    }

    func setRate(_ rate: Float) {
        self.rate = rate
        player?.rate = rate
    }

    func seek(to seconds: Double) {
        guard seconds.isFinite else { return }
        position = max(0, min(seconds, player?.duration ?? seconds))
        player?.currentTime = position
        SessionDiagnostics.shared.record(.seek(target: seconds, applied: position))
    }

    func pause() {
        ticker?.cancel()
        ticker = nil
        if let preparation {
            preparation.cancel()
            self.preparation = nil
            isPlaying = false
            return
        }
        guard isPlaying else { return }
        position = player?.currentTime ?? position
        SessionDiagnostics.shared.record(.paused(position: position))
        player?.pause()
        isPlaying = false
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }

    private enum PlaybackError: LocalizedError {
        case cannotPlay
        var errorDescription: String? { "The local recording could not be played." }
    }
}
