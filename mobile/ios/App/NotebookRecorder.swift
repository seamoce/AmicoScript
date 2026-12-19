import AmicoCore
import SwiftUI
import UIKit

struct NotebookRecorder: View {
    let model: Workstation
    let previousClipID: UUID?
    let recovery: RecordingDraft?
    let finish: (Bool) -> Void

    @State private var discard = false
    @State private var savedSheet: Clip?
    @State private var transcribeAfterSheet = false
    @Environment(\.openURL) private var openURL
    @Environment(\.dynamicTypeSize) private var textSize

    private var completedClip: Clip? {
        guard model.phase == .idle, model.clip?.id != previousClipID else { return nil }
        return model.clip
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 20) {
                    if model.microphonePermissionDenied { permissionPanel }
                    else if model.phase == .idle, completedClip == nil {
                        if let notice = model.notice {
                            NotebookEmpty(symbol: "exclamationmark.triangle", title: ui("Unable to save recording"), subtitle: notice)
                        } else {
                            NotebookEmpty(symbol: "mic.slash", title: ui("Unable to start recording"),
                                          subtitle: model.error ?? ui("You can try again or import an audio file."))
                            NotebookButton(ui("Try again")) { model.startRecording(from: recovery) }
                        }
                        NotebookButton(ui("Close"), tone: .quiet) { finish(false) }
                    } else { capturePanel }
                }
                .padding(.top, 20)
                .notebookColumn()
            }
            .notebookPage()
            .notebookBar(ui("New recording"))
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    NotebookIcon(symbol: "xmark", title: ui("Close")) {
                        if model.phase == .recording { askToDiscard() }
                        else { if model.phase == .requestingMicrophone { model.stop() }; finish(false) }
                    }
                    .disabled(model.phase == .savingRecording)
                }
            }
            .safeAreaInset(edge: .bottom, spacing: 0) {
                if model.phase == .recording { recordingDock }
            }
        }
        .confirmationDialog(ui("Discard this recording?"), isPresented: $discard, titleVisibility: .visible) {
            Button(ui("Discard recording"), role: .destructive) { model.discardActiveRecording(); finish(false) }
            Button(ui("Keep recording"), role: .cancel) {}
        } message: { Text(ui("The original audio file will be deleted. This cannot be undone.")) }
        .sheet(item: $savedSheet, onDismiss: { finish(transcribeAfterSheet) }) { clip in
            RecordedClipDrawer(clip: clip, model: model) { transcribe in
                transcribeAfterSheet = transcribe
                savedSheet = nil
            }.interactiveDismissDisabled(false)
        }
        .onChange(of: completedClip?.id, initial: true) { _, _ in
            if let completedClip {
                savedSheet = completedClip
                UIAccessibility.post(notification: .announcement, argument: ui("Recording saved"))
            }
        }
        .onChange(of: model.phase) { _, phase in
            if phase == .recording { UIAccessibility.post(notification: .announcement, argument: ui("Recording")) }
        }
        .onChange(of: model.recordingPaused) { _, paused in
            guard model.phase == .recording else { return }
            let key = model.recordingPause == .interruption ? "Recording interrupted. Tap the microphone to resume." : paused ? "Paused" : "Recording"
            UIAccessibility.post(notification: .announcement, argument: ui(key))
        }
    }

    private var capturePanel: some View {
        VStack(spacing: 32) {
            let isRecording = model.phase == .recording
            if isRecording || model.phase == .savingRecording || completedClip != nil {
                RecordingWaveform(isMeasuring: isRecording, isPaused: model.recordingPaused, readPeak: model.recordingPeakPower)
                    .frame(height: textSize.isAccessibilitySize ? 75 : 170)
            }
            if isRecording {
                // The recorder owns the time; refresh often enough that no second is skipped.
                TimelineView(.animation(minimumInterval: 0.2, paused: model.recordingPaused)) { _ in
                    elapsedTime(model.recordingElapsed())
                }
                Label(ui(model.recordingPaused ? "Paused" : "Recording"), systemImage: model.recordingPaused ? "pause.fill" : "circle.fill")
                    .font(PlexType.sans(17, .medium))
                    .foregroundStyle(model.recordingPaused ? Palette.warning : Palette.danger)
                if model.recordingPaused, let error = model.error {
                    Text(error).font(PlexType.sans(15)).foregroundStyle(Palette.danger).multilineTextAlignment(.center)
                } else if model.recordingPause == .interruption {
                    Text(ui("Recording interrupted. Tap the microphone to resume."))
                        .font(PlexType.sans(15)).foregroundStyle(Palette.inkMuted).multilineTextAlignment(.center)
                }
            } else if let clip = completedClip {
                elapsedTime(clip.duration)
            } else {
                ProgressView(model.phase == .savingRecording ? ui("Saving recording") : ui("Preparing microphone"))
                    .font(PlexType.sans(17))
            }
        }
        .padding(.top, 60)
    }

    private func elapsedTime(_ elapsed: Double) -> some View {
        Text(clockText(elapsed)).font(PlexType.mono(68, .medium, relativeTo: .largeTitle))
            .lineLimit(1).minimumScaleFactor(0.6)
            .accessibilityLabel(ui("Recording elapsed time"))
            .accessibilityValue(spokenTime(elapsed))
    }

    /// Never discard a paused draft implicitly, even if a call arrived just after start.
    private func askToDiscard() {
        if model.recordingElapsed() < 5, !model.recordingPaused { model.discardActiveRecording(); finish(false) }
        else { discard = true }
    }

    private var recordingDock: some View {
        let layout = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 8)) : AnyLayout(HStackLayout(spacing: 12))
        return layout {
            NotebookButton(ui("Discard"), tone: .neutral, fillsWidth: false) { askToDiscard() }
            if !textSize.isAccessibilitySize { Spacer(minLength: 0) }
            Button { if model.recordingPaused { model.resumeRecording() } else { model.pauseRecording() } } label: {
                Image(systemName: model.recordingPaused ? "mic" : "pause.fill").font(.system(size: 26, weight: .bold))
                    .foregroundStyle(Palette.onDanger)
                    .frame(width: 88, height: 88).background(Palette.danger, in: Circle())
            }
            .buttonStyle(NotebookPress()).accessibilityLabel(ui(model.recordingPaused ? "Resume" : "Pause"))
            if !textSize.isAccessibilitySize { Spacer(minLength: 0) }
            NotebookButton(ui("Done"), tone: .quiet, fillsWidth: false) { model.stopRecording() }
        }
        .padding(.vertical, 16).notebookColumn().background(Palette.canvas)
    }

    private var permissionPanel: some View {
        VStack(spacing: 14) {
            NotebookEmpty(symbol: "mic.slash", title: ui("The microphone is off for AmicoScript"),
                          subtitle: ui("Turn it on in iPhone Settings to record. You can still import a file."))
            NotebookButton(ui("Open Settings")) {
                guard let url = URL(string: UIApplication.openSettingsURLString) else { return }
                openURL(url)
            }
            NotebookButton(ui("Later"), tone: .secondary) { finish(false) }
        }
    }
}

private struct RecordedClipDrawer: View {
    let clip: Clip
    let model: Workstation
    let finish: (Bool) -> Void

    @State private var title: String
    @State private var people: [String] = []
    @State private var error: String?

    init(clip: Clip, model: Workstation, finish: @escaping (Bool) -> Void) {
        self.clip = clip
        self.model = model
        self.finish = finish
        _title = State(initialValue: clip.createdAt.map {
            ui("Recording, %@", $0.formatted(date: .abbreviated, time: .shortened))
        } ?? clip.displayTitle)
    }

    var body: some View {
        NotebookDrawer(title: ui("Save recording"), detent: .height(505)) {
            NotebookDrawerField(title: ui("Title"), text: $title)
            LabeledContent {
                Text(clockText(clip.duration)).font(PlexType.mono(15)).foregroundStyle(Palette.inkMuted)
            } label: {
                Text(ui("Length")).font(PlexType.sans(17))
            }
            PeopleChips(people: $people)
            if let notice = model.notice { Text(notice).foregroundStyle(Palette.inkMuted) }
            if let error { Text(error).foregroundStyle(Palette.danger) }
            VStack(spacing: 8) {
                NotebookButton(ui("Save and transcribe")) { saveTitle(transcribe: true) }
                NotebookButton(ui("Save only"), tone: .secondary) { saveTitle(transcribe: false) }
            }.disabled(title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        }
        .onChange(of: people, initial: true) { _, names in
            do { try model.savePeople(names, for: clip.id) }
            catch { self.error = error.localizedDescription }
        }
    }

    private func saveTitle(transcribe: Bool) {
        do {
            try model.savePeople(people, for: clip.id)
            try model.rename(clip.id, to: title)
            finish(transcribe)
        }
        catch { self.error = error.localizedDescription }
    }
}
