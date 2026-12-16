import AppIntents
import Foundation

struct PauseRecordingIntent: LiveActivityIntent {
    static let title: LocalizedStringResource = "Pause recording"
    static let authenticationPolicy: IntentAuthenticationPolicy = .alwaysAllowed
    static let isDiscoverable = false

    @Parameter(title: "Recording ID") var recordingID: String

    init() {}
    init(recordingID: UUID) { self.recordingID = recordingID.uuidString }

    func perform() async throws -> some IntentResult {
        await RecordingActivityCommands.run(.pause, recordingID: recordingID)
        return .result()
    }
}

struct ResumeRecordingIntent: LiveActivityIntent {
    static let title: LocalizedStringResource = "Resume recording"
    static let authenticationPolicy: IntentAuthenticationPolicy = .requiresLocalDeviceAuthentication
    static let isDiscoverable = false
    static let openAppWhenRun = true
    @available(iOS 26.0, *) static let supportedModes: IntentModes = .foreground(.immediate)

    @Parameter(title: "Recording ID") var recordingID: String

    init() {}
    init(recordingID: UUID) { self.recordingID = recordingID.uuidString }

    func perform() async throws -> some IntentResult {
        await RecordingActivityCommands.run(.resume, recordingID: recordingID)
        return .result()
    }
}

struct StopRecordingIntent: LiveActivityIntent {
    static let title: LocalizedStringResource = "Stop and save recording"
    static let isDiscoverable = false
    static let openAppWhenRun = true
    @available(iOS 26.0, *) static let supportedModes: IntentModes = .foreground(.immediate)

    @Parameter(title: "Recording ID") var recordingID: String

    init() {}
    init(recordingID: UUID) { self.recordingID = recordingID.uuidString }

    func perform() async throws -> some IntentResult {
        await RecordingActivityCommands.run(.stop, recordingID: recordingID)
        return .result()
    }
}

/// LiveActivityIntent runs in the app process, where the recorder registers its handler.
/// A delayed tap or an activity left over after process death must never affect a new recording.
@MainActor
final class RecordingActivityCommands {
    enum Command { case pause, resume, stop }

    private static var active: (id: UUID, run: @MainActor (Command) async -> Void)?

    static func register(_ id: UUID, run: @escaping @MainActor (Command) async -> Void) {
        active = (id, run)
    }

    static func unregister(_ id: UUID) {
        if active?.id == id { active = nil }
    }

    static func run(_ command: Command, recordingID: String) async {
        guard let id = UUID(uuidString: recordingID), let active, active.id == id else { return }
        await active.run(command)
    }
}
