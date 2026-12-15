import AmicoCore
import SwiftUI
import UIKit
import UniformTypeIdentifiers

@main
struct AmicoScriptApp: App {
    var body: some Scene { WindowGroup { WorkbenchView() } }
}

private struct WorkbenchView: View {
    @State private var model = Workstation()
    @State private var playback = RecordingPlayback()
    @State private var importing = false
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        NavigationStack {
            List {
                Section("Capture") {
                    if model.phase == .recording {
                        Button("Stop and save recording", systemImage: "stop.circle") { model.stopRecording() }
                    } else {
                        Button("Record", systemImage: "mic") { playback.pause(); model.startRecording() }
                            .disabled(model.busy || !model.available)
                        Button("Import M4A or WAV", systemImage: "square.and.arrow.down") {
                            playback.pause()
                            importing = true
                        }.disabled(model.busy || !model.available)
                    }
                    if model.busy { Text(model.phase.title).foregroundStyle(.secondary) }
                    if let error = model.error { Text(error).foregroundStyle(.red) }
                    if let notice = model.notice { Text(notice).foregroundStyle(.secondary) }
                }
                Section("Local recordings") {
                    ForEach(model.clips) { clip in
                        Button {
                            model.selectClip(clip)
                        } label: {
                            HStack {
                                Text(clip.displayTitle)
                                Spacer()
                                if clip.id == model.clip?.id { Image(systemName: "checkmark") }
                            }
                        }.disabled(model.busy)
                    }
                    ForEach(model.pendingRecordings) { draft in
                        if draft.duration != nil {
                            Button("Recover unfinished recording") { model.saveRecording(draft) }.disabled(model.busy)
                        }
                    }
                }
                Section("Transcription") {
                    Picker("Model", selection: Binding(get: { model.engine }, set: model.selectEngine)) {
                        ForEach(Engine.allCases) { engine in Text(engine.title).tag(engine) }
                    }.disabled(model.busy)
                    if model.phase == .transcribing || model.phase == .warmLoad {
                        Button("Pause transcription") { model.stop() }
                    } else if model.setup == nil {
                        Button("Download and prepare model") { playback.pause(); model.prepare() }.disabled(model.busy)
                    } else if model.clip != nil {
                        Button("Transcribe") { playback.pause(); model.start(resume: false) }.disabled(model.busy)
                        if let job = model.job, !job.isComplete, job.completedSeconds > 0 {
                            Button("Resume transcription") { playback.pause(); model.start(resume: true) }.disabled(model.busy)
                        }
                    }
                    if let clip = model.clip {
                        Button(playback.isPlaying ? "Pause audio" : "Play \(clip.displayTitle)") {
                            if playback.isPlaying { playback.pause() } else { play() }
                        }.disabled(model.busy)
                    }
                    ForEach(model.segments) { segment in
                        Button(segment.text) { play(at: segment.start) }.disabled(model.busy)
                    }
                }
            }.navigationTitle("AmicoScript")
        }
        .fileImporter(isPresented: $importing, allowedContentTypes: [.wav, .mpeg4Audio]) { result in
            switch result {
            case let .success(url): model.importAudio(url)
            case let .failure(error): model.error = error.localizedDescription
            }
        }
        .onChange(of: model.audioURL, initial: true) { _, url in playback.select(url) }
        .onChange(of: scenePhase) { _, phase in
            if phase == .background { playback.pause(); model.stop(reason: .background) }
        }
        .onChange(of: scenePhase == .active && model.keepsDisplayAwake, initial: true) { _, awake in
            UIApplication.shared.isIdleTimerDisabled = awake
        }
        .onDisappear { UIApplication.shared.isIdleTimerDisabled = false }
    }

    private func play(at time: Double? = nil) {
        playback.select(model.audioURL)
        do { try playback.play(from: time) }
        catch { model.error = error.localizedDescription }
    }
}
