import AmicoCore
import Darwin
import Foundation
import UIKit

struct BenchmarkReport: Encodable {
    let schemaVersion = 1
    let model: EngineSpec
    let modelPreparation: PreparationTiming?
    let audioSHA256: String
    let audioDurationSeconds: Double
    let completedAudioSeconds: Double
    let processingSeconds: Double
    let checkpointProcessingRTF: Double?
    let sustainedRealTimeFactor: Double?
    let complete: Bool
    let completedWindows: Int
    let strideSeconds = TranscriptionRunner.stride
    let contextSecondsEachSide = TranscriptionRunner.context
    let wordTimingsUsedForStitching = true
    let wordTimestampsInTranscript: Bool
    let attempts: [RunAttempt]

    init(clip: Clip, job: Job) {
        model = .forEngine(job.options.engine)
        modelPreparation = job.modelPreparation
        audioSHA256 = clip.sha256
        audioDurationSeconds = job.duration
        completedAudioSeconds = job.completedSeconds
        processingSeconds = job.processingSeconds
        checkpointProcessingRTF = job.rtf
        if job.isComplete, job.attempts.count == 1, let health = job.attempts.first?.health, health.endedNormally {
            sustainedRealTimeFactor = health.wallSeconds / job.duration
        } else {
            sustainedRealTimeFactor = nil
        }
        complete = job.isComplete
        completedWindows = job.nextWindow
        wordTimestampsInTranscript = job.options.includeWords
        attempts = job.attempts
    }
}

extension BenchmarkPlatform {
    static var current: Self {
        var info = utsname()
        uname(&info)
        let deviceIdentifier = withUnsafeBytes(of: &info.machine) {
            String(decoding: $0.prefix { $0 != 0 }, as: UTF8.self)
        }
        let hardware: String = ProcessInfo.processInfo.environment["SIMULATOR_MODEL_IDENTIFIER"] ?? deviceIdentifier
        #if targetEnvironment(simulator)
        let simulator = true
        #else
        let simulator = false
        #endif
        let version = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "unknown"
        return Self(hardware: hardware, os: ProcessInfo.processInfo.operatingSystemVersionString, simulator: simulator,
                    lowPowerMode: ProcessInfo.processInfo.isLowPowerModeEnabled, appVersion: version)
    }
}

@MainActor
final class RunMeter {
    private let start = ContinuousClock.now
    private let first = ProcessInfo.processInfo.thermalState
    private let battery: Double?
    private let power: String
    private var highest: ProcessInfo.ThermalState
    private var peak: UInt64?
    private var polling: Task<Void, Never>?

    init() {
        highest = first
        UIDevice.current.isBatteryMonitoringEnabled = true
        battery = Self.batteryPercent()
        power = Self.powerState()
        sample()
        polling = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(for: .milliseconds(250))
                if Task.isCancelled { break }
                self?.sample()
            }
        }
    }

    func snapshot(complete: Bool = false) -> RunHealth {
        sample()
        return RunHealth(peakFootprintBytes: peak, initialThermal: Self.label(first), highestThermal: Self.label(highest),
                         finalThermal: Self.label(ProcessInfo.processInfo.thermalState), initialBatteryPercent: battery,
                         finalBatteryPercent: Self.batteryPercent(), initialPower: power, finalPower: Self.powerState(),
                         wallSeconds: start.duration(to: .now).secondsValue, endedNormally: complete)
    }

    func stop() {
        polling?.cancel()
        polling = nil
        UIDevice.current.isBatteryMonitoringEnabled = false
    }

    private func sample() {
        if let memory = Self.footprint() { peak = max(peak ?? 0, memory) }
        let state = ProcessInfo.processInfo.thermalState
        if state.rawValue > highest.rawValue { highest = state }
    }

    private static func batteryPercent() -> Double? {
        let level = UIDevice.current.batteryLevel
        return level >= 0 ? (Double(level) * 100).rounded() : nil
    }

    private static func powerState() -> String {
        switch UIDevice.current.batteryState {
        case .unplugged: "unplugged"
        case .charging: "charging"
        case .full: "full"
        case .unknown: "unknown"
        @unknown default: "unknown"
        }
    }

    private static func label(_ state: ProcessInfo.ThermalState) -> String {
        switch state {
        case .nominal: "nominal"
        case .fair: "fair"
        case .serious: "serious"
        case .critical: "critical"
        @unknown default: "unknown"
        }
    }

    private static func footprint() -> UInt64? {
        var info = task_vm_info_data_t()
        var count = mach_msg_type_number_t(MemoryLayout<task_vm_info_data_t>.size / MemoryLayout<integer_t>.size)
        let result = withUnsafeMutablePointer(to: &info) {
            $0.withMemoryRebound(to: integer_t.self, capacity: Int(count)) {
                task_info(mach_task_self_, task_flavor_t(TASK_VM_INFO), $0, &count)
            }
        }
        return result == KERN_SUCCESS ? info.phys_footprint : nil
    }
}
