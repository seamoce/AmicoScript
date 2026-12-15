import AmicoCore
import SwiftUI
import UIKit

struct NotebookRecorder: View {
    let model: Workstation
    let previousClipID: UUID?
    let finish: (Bool) -> Void

    @State private var discard = false
    @State private var title = ""
    @State private var saveError: String?
    @Environment(\.openURL) private var openURL
    @Environment(\.dynamicTypeSize) private var textSize

    private var saved: Clip? {
        guard model.phase == .idle, model.clip?.id != previousClipID else { return nil }
        return model.clip
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 20) {
                    if let saved { savedPanel(saved) }
                    else if model.microphonePermissionDenied { permissionPanel }
                    else if model.phase == .idle {
                        NotebookEmpty(symbol: "mic.slash", title: ui("Unable to start recording"),
                                      subtitle: model.error ?? ui("You can try again or import an audio file."))
                        NotebookButton(ui("Try again")) { model.startRecording() }
                        NotebookButton(ui("Close"), tone: .quiet) { finish(false) }
                    } else { capturePanel }
                }
                .padding(.top, 20)
                .notebookColumn()
            }
            .notebookPage()
            .notebookBar(saved == nil ? ui("New recording") : ui("Recording saved"))
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    NotebookIcon(symbol: "xmark", title: ui("Close")) {
                        if model.phase == .recording { discard = true }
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
        .onChange(of: saved?.id, initial: true) { _, _ in
            if let saved {
                title = saved.createdAt.map { ui("Recording, %@", $0.formatted(date: .abbreviated, time: .shortened)) } ?? saved.displayTitle
                UIAccessibility.post(notification: .announcement, argument: ui("Recording saved"))
            }
        }
        .onChange(of: model.phase) { _, phase in
            if phase == .recording { UIAccessibility.post(notification: .announcement, argument: ui("Recording")) }
        }
    }

    private var capturePanel: some View {
        VStack(spacing: 32) {
            // No metering data is available from the recorder yet. A flat trace
            // is intentionally used instead of suggesting a fake audio level.
            GeometryReader { proxy in
                HStack(spacing: 5) {
                    ForEach(0..<45) { _ in
                        Capsule().fill(Palette.mark)
                            .frame(width: 3, height: 3)
                    }
                }
                .frame(width: proxy.size.width, height: proxy.size.height)
                .clipped()
            }
            .frame(height: textSize.isAccessibilitySize ? 75 : 170)
            .accessibilityHidden(true)
            if let start = model.recordingStartedAt, model.phase == .recording {
                TimelineView(.periodic(from: start, by: 1)) { context in
                    let elapsed = context.date.timeIntervalSince(start)
                    Text(clockText(elapsed)).font(PlexType.mono(68, .medium, relativeTo: .largeTitle))
                        .lineLimit(1).minimumScaleFactor(0.6)
                        .accessibilityLabel(ui("Recording elapsed time"))
                        .accessibilityValue(spokenTime(elapsed))
                }
                Label(ui("Recording"), systemImage: "circle.fill").font(PlexType.sans(17, .medium)).foregroundStyle(Palette.danger)
            } else {
                ProgressView(model.phase == .savingRecording ? ui("Saving recording") : ui("Preparing microphone"))
                    .font(PlexType.sans(17))
            }
        }
        .padding(.top, 60)
    }

    private var recordingDock: some View {
        let layout = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 8)) : AnyLayout(HStackLayout(spacing: 12))
        return layout {
            NotebookButton(ui("Discard"), tone: .quiet, fillsWidth: false) { discard = true }
            if !textSize.isAccessibilitySize { Spacer(minLength: 0) }
            Button { model.stopRecording() } label: {
                Image(systemName: "stop.fill").font(.system(size: 26, weight: .bold))
                    .foregroundStyle(Palette.onDanger)
                    .frame(width: 88, height: 88).background(Palette.danger, in: Circle())
            }
            .buttonStyle(NotebookPress()).accessibilityLabel(ui("Stop and save recording"))
            if !textSize.isAccessibilitySize { Spacer(minLength: 0) }
            NotebookButton(ui("Done"), tone: .quiet, fillsWidth: false) { model.stopRecording() }
        }
        .padding(.vertical, 16).notebookColumn().background(Palette.canvas)
    }

    private func savedPanel(_ clip: Clip) -> some View {
        VStack(alignment: .leading, spacing: 16) {
            Label(ui("Recording saved"), systemImage: "checkmark.circle.fill")
                .font(PlexType.sans(28, .bold, relativeTo: .title)).foregroundStyle(Palette.good)
            TextField(ui("Title"), text: $title).font(PlexType.sans(17)).padding(14)
                .background(Palette.surface, in: RoundedRectangle(cornerRadius: 13))
            LabeledContent(ui("Length"), value: clockText(clip.duration)).font(PlexType.mono(15))
            if let notice = model.notice { Text(notice).foregroundStyle(Palette.inkMuted) }
            if let saveError { Text(saveError).foregroundStyle(Palette.danger) }
            NotebookButton(ui("Transcribe")) { saveTitle(clip, transcribe: true) }.disabled(blank)
            NotebookButton(ui("Not now"), tone: .secondary) { saveTitle(clip, transcribe: false) }.disabled(blank)
        }.frame(maxWidth: .infinity, alignment: .leading)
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

    private var blank: Bool { title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }

    private func saveTitle(_ clip: Clip, transcribe: Bool) {
        do { try model.rename(clip.id, to: title); finish(transcribe) }
        catch { saveError = error.localizedDescription }
    }
}
