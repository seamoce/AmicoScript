import AmicoCore
import SwiftUI
import UIKit

@main
struct AmicoScriptApp: App {
    #if DEBUG || DIARIZATION_SPIKE
    init() { DiarizationSpike.startIfRequested() }
    #endif

    var body: some Scene {
        WindowGroup { NotebookRoot() }
    }
}

private enum NotebookRoute: Hashable {
    case reading(UUID, focus: Int?, prepare: Bool)
    case settings, models, diagnostics, welcome, about
}

private struct NotebookRoot: View {
    @State private var model = Workstation()
    @State private var playback = RecordingPlayback()
    @State private var path: [NotebookRoute] = []
    @State private var importing = false
    @State private var importedClipWillOpen = false
    @State private var recording = false
    @State private var recordingStartedWith: UUID?
    @State private var recordingRecovery: RecordingDraft?
    @State private var openSavedRecording = false
    @State private var onboarding = false
    @AppStorage("libraryWelcomeSeen") private var welcomeSeen = false
    @AppStorage("notebookAppearance") private var appearance: NotebookAppearance = .system
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        NavigationStack(path: $path) {
            RecordingLibrary(
                model: model,
                open: { open($0) },
                transcribe: { open(LibraryHit(clip: $0), prepare: true) },
                settings: { path.append(.settings) },
                importAudio: { importing = true },
                record: { record() },
                recover: { record(from: $0) }
            )
            .navigationDestination(for: NotebookRoute.self) { route in
                switch route {
                case let .reading(id, focus, prepare):
                    if model.clip?.id == id {
                        TranscriptReader(model: model, playback: playback, focus: focus, prepareOnAppear: prepare)
                    }
                case .settings:
                    NotebookSettings(appearance: $appearance, models: { path.append(.models) },
                                     diagnostics: { path.append(.diagnostics) }, welcome: { path.append(.welcome) },
                                     about: { path.append(.about) })
                case .models:
                    NotebookModels(model: model)
                case .diagnostics:
                    NotebookDiagnostics(model: model)
                case .welcome:
                    NotebookWelcome(model: model, allowsSetup: false) { path.removeLast() }
                        .notebookBar(ui("Welcome"))
                case .about:
                    NotebookAbout()
                }
            }
        }
        .font(PlexType.sans(17))
        .tint(Palette.brand)
        .task {
            #if DIARIZATION_VALIDATION
            if ProcessInfo.processInfo.environment["AMICO_SPEAKER_VALIDATION_INPUTS"] != nil {
                await SpeakerValidation.runIfRequested(model)
                return
            }
            #endif
            if !welcomeSeen && model.available && model.clips.isEmpty && model.pendingRecordings.isEmpty && !model.hasPreparedModel && !model.hasSharedAudioWaiting {
                onboarding = true
            } else { importSharedAudioIfReady() }
        }
        .fullScreenCover(isPresented: $onboarding, onDismiss: importSharedAudioIfReady) {
            NotebookWelcome(model: model) {
                welcomeSeen = true
                onboarding = false
            }
            .interactiveDismissDisabled()
        }
        .fullScreenCover(isPresented: $recording, onDismiss: {
            if openSavedRecording, let clip = model.clip {
                openSavedRecording = false
                let ready = model.setup != nil
                path.append(.reading(clip.id, focus: nil, prepare: !ready))
                if ready {
                    playback.pause()
                    model.start(resume: false)
                }
            }
            importSharedAudioIfReady()
        }) {
            NotebookRecorder(model: model, previousClipID: recordingStartedWith, recovery: recordingRecovery) { startTranscription in
                openSavedRecording = startTranscription
                recording = false
            }
            .interactiveDismissDisabled()
        }
        .fileImporter(isPresented: $importing, allowedContentTypes: SharedAudioInbox.pickerTypes) { result in
            switch result {
            case let .success(url):
                importedClipWillOpen = true
                playback.pause()
                model.importAudio(url)
            case let .failure(error): model.error = error.localizedDescription
            }
        }
        .onChange(of: model.audioURL, initial: true) { _, url in playback.select(url) }
        .onChange(of: model.clip?.id) { _, id in
            if importedClipWillOpen, let id {
                importedClipWillOpen = false
                path.append(.reading(id, focus: nil, prepare: true))
            }
        }
        .onChange(of: model.phase) { _, phase in
            if phase == .idle {
                if model.error != nil { importedClipWillOpen = false }
                importSharedAudioIfReady()
            }
        }
        .onChange(of: scenePhase) { _, phase in
            switch phase {
            case .background:
                SessionDiagnostics.shared.record(.background)
                playback.pause()
                model.stop(reason: .background)
            case .active:
                SessionDiagnostics.shared.record(.active)
                model.resumeRequestedCaptureIfNeeded()
                importSharedAudioIfReady()
            case .inactive:
                SessionDiagnostics.shared.record(.inactive)
            @unknown default: break
            }
        }
        .onChange(of: scenePhase == .active && model.keepsDisplayAwake, initial: true) { _, awake in
            UIApplication.shared.isIdleTimerDisabled = awake
        }
        .onDisappear { UIApplication.shared.isIdleTimerDisabled = false }
        .preferredColorScheme(appearance.colorScheme)
    }

    private func importSharedAudioIfReady() {
        guard scenePhase == .active, !recording, !onboarding, !importing else { return }
        model.importSharedAudioIfNeeded()
    }

    private func record(from draft: RecordingDraft? = nil) {
        playback.pause()
        recordingRecovery = draft
        recordingStartedWith = model.clip?.id
        recording = true
        model.startRecording(from: draft)
    }

    private func open(_ hit: LibraryHit, prepare: Bool = false) {
        if !model.busy { model.openLibraryHit(hit) }
        guard model.clip?.id == hit.clip.id else { return }
        playback.select(model.audioURL)
        if let position = hit.timestamp {
            playback.pause()
            playback.seek(to: position)
        }
        path.append(.reading(hit.clip.id, focus: hit.segmentID, prepare: prepare))
    }
}
